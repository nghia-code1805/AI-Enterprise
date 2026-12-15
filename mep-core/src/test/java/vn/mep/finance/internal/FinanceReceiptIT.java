package vn.mep.finance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Quỹ và phiếu thu FIN-RCV (ADR 0035, mục 4.1 và 6 của đặc tả) trên PostgreSQL thật, đi hết đường: lập phiếu, trình, duyệt bởi
 * người khác → sự kiện vào outbox → worker chạy handler kế toán → bút toán Nợ tài khoản quỹ / Có 131, đóng khoản công nợ được chỉ
 * đích danh, phần dư thành tiền ứng trước, phiếu sang {@code POSTED}. Cùng các kiểm tra tham chiếu, ngừng dùng quỹ, thiếu quy tắc
 * (hàng đợi lỗi của kế toán), khởi tạo quy tắc mặc định chạy lại không hại, cách ly tenant và đồng thời.
 */
@MepWorkerIntegrationTest
class FinanceReceiptIT {

    private static final String RECEIPTS = "/api/receipts";
    private static final String CASH = "/api/cash-accounts";
    private static final String VOUCHER = "JOURNAL_VOUCHER";

    private static final String[] CASH_MANAGER = {
        "finance.cash-account:read", "finance.cash-account:create", "finance.cash-account:update"
    };
    private static final String[] MAKER = {"finance.receipt:read", "finance.receipt:create"};
    private static final String[] APPROVER = {"finance.receipt:read", "finance.receipt:approve"};
    private static final String[] PARTNER_MAKER = {"masterdata.customer:create"};
    private static final String[] PARTNER_APPROVER = {"masterdata.customer:approve"};

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    GeneralLedger ledger;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private record Company(UUID tenant, UUID orgUnit, UUID maker, UUID approver, UUID customer, UUID cash) {

        RequestPostProcessor asCashManager() {
            return authentication(TestPrincipals.user(tenant, maker, CASH_MANAGER));
        }

        RequestPostProcessor asMaker() {
            return authentication(TestPrincipals.user(tenant, maker, MAKER));
        }

        RequestPostProcessor asApprover() {
            return authentication(TestPrincipals.user(tenant, approver, APPROVER));
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-01T03:00:00Z"));
    }

    @Test
    void anApprovedReceiptPostsCashAgainstReceivableClosesTheNamedVoucherAndKeepsTheRestAsPrepayment()
            throws Exception {
        Company company = company(true);
        UUID voucher = UUID.randomUUID();
        postReceivable(company, voucher, "1000000");
        UUID item = itemId(company, VOUCHER, voucher);

        MvcResult created = mvc.perform(
                        postJson(RECEIPTS, receipt(company, "2026-05-10", "1500000", allocation(voucher, "1000000")))
                                .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.amount").value("1500000"))
                .andExpect(jsonPath("$.unallocatedAmount").value("500000"))
                .andReturn();
        String id = idOf(created);

        mvc.perform(postJson(RECEIPTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        mvc.perform(postJson(RECEIPTS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(authentication(TestPrincipals.user(company.tenant(), company.maker(), APPROVER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));
        mvc.perform(postJson(RECEIPTS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.docNo").value("PT-2026-000001"));

        processor.processBatch();

        assertThat(postingEventStatus(company, UUID.fromString(id))).isEqualTo("POSTED");
        mvc.perform(get(RECEIPTS + "/" + id).with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
        List<Map<String, Object>> lines = entryLines(company, UUID.fromString(id));
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).containsEntry("account_code", "111");
        assertThat((BigDecimal) lines.get(0).get("debit")).isEqualByComparingTo("1500000");
        assertThat(lines.get(1)).containsEntry("system_code", "131").containsEntry("partner_id", company.customer());
        assertThat((BigDecimal) lines.get(1).get("credit")).isEqualByComparingTo("1000000");
        assertThat(lines.get(2)).containsEntry("system_code", "131").containsEntry("partner_id", company.customer());
        assertThat((BigDecimal) lines.get(2).get("credit")).isEqualByComparingTo("500000");

        assertThat(openAmount(company, item))
                .as("hóa đơn được chỉ đích danh đã đóng")
                .isEqualByComparingTo("0");
        List<Map<String, Object>> prepayments = inTenant(
                company.tenant(),
                () -> jdbc.sql("select side, open_amount from acc.open_item where source_doc_type = 'RECEIPT'"
                                + " and source_doc_id = :d and open_amount > 0")
                        .param("d", UUID.fromString(id))
                        .query()
                        .listOfRows());
        assertThat(prepayments).as("phần chưa phân bổ nằm lại bên Có 131").hasSize(1);
        assertThat(prepayments.get(0)).containsEntry("side", "CREDIT");
        assertThat((BigDecimal) prepayments.get(0).get("open_amount")).isEqualByComparingTo("500000");
        assertThat(postingEventStatus(company, UUID.fromString(id))).isEqualTo("POSTED");

        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        company.tenant(),
                        "update fin.receipt_line set amount = 1 where receipt_id = '" + id + "'"))
                .as("dòng của phiếu đã ghi sổ không sửa được")
                .isEqualTo("MEP02");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, company.tenant(), "delete from fin.receipt where id = '" + id + "'"))
                .isEqualTo("MEP01");
        mvc.perform(put(RECEIPTS + "/" + id)
                        .header("If-Match", "\"3\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt(company, "2026-05-10", "1500000"))
                        .with(company.asMaker()))
                .andExpect(status().isConflict());
    }

    @Test
    void aReceiptWithoutAllocationBecomesPurePrepayment() throws Exception {
        Company company = company(true);
        String id = approvedReceipt(company, "2026-05-12", "700000");

        processor.processBatch();

        assertThat(postingEventStatus(company, UUID.fromString(id))).isEqualTo("POSTED");
        List<Map<String, Object>> lines = entryLines(company, UUID.fromString(id));
        assertThat(lines).hasSize(2);
        assertThat((BigDecimal) lines.get(1).get("credit")).isEqualByComparingTo("700000");
        assertThat(postingEventStatus(company, UUID.fromString(id))).isEqualTo("POSTED");
    }

    @Test
    void withoutADefaultRuleTheEventLandsInTheAccountantQueueAndTheReceiptStaysApproved() throws Exception {
        Company company = company(false);
        String id = approvedReceipt(company, "2026-05-12", "700000");

        processor.processBatch();

        assertThat(postingEventStatus(company, UUID.fromString(id))).startsWith("ERROR MEP-ACC-POSTING-RULE-NOT-FOUND");
        mvc.perform(get(RECEIPTS + "/" + id).with(company.asApprover()))
                .andExpect(jsonPath("$.status").value("APPROVED"));
        assertThat(count(company, "select count(*) from acc.journal_entry where source_doc_id = '" + id + "'"))
                .isZero();
    }

    @Test
    void tenantInitializersAreIdempotentAndTheDefaultRuleCoversTheReceiptEvent() {
        Company company = anEmptyTenant();
        for (int i = 0; i < 2; i++) {
            runInitializers(company);
        }
        assertThat(count(company, "select count(*) from acc.posting_rule where event_code = 'FIN-RCV'"))
                .isEqualTo(1);
        assertThat(count(
                        company,
                        "select count(*) from acc.posting_rule_line l join acc.posting_rule r on r.id = l.posting_rule_id"
                                + " where r.event_code = 'FIN-RCV'"))
                .isEqualTo(3);
    }

    @Test
    void referencesAndAllocationsAreValidated() throws Exception {
        Company company = company(true);
        UUID voucher = UUID.randomUUID();

        mvc.perform(postJson(RECEIPTS, receipt(company, "2026-05-10", "100000", allocation(voucher, "150000")))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-RECEIPT-INVALID"));
        mvc.perform(postJson(
                                RECEIPTS,
                                receipt(
                                        company,
                                        "2026-05-10",
                                        "100000",
                                        allocation(voucher, "50000"),
                                        allocation(voucher, "50000")))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(postJson(RECEIPTS, receipt(company, "2026-05-10", "100000.5"))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson(RECEIPTS, receipt(company, "2026-05-10", "0")).with(company.asMaker()))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson(
                                RECEIPTS,
                                receipt(company, "2026-05-10", "100000")
                                        .replace(
                                                company.customer().toString(),
                                                UUID.randomUUID().toString()))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
        mvc.perform(postJson(
                                RECEIPTS,
                                receipt(company, "2026-05-10", "100000")
                                        .replace(
                                                company.cash().toString(),
                                                UUID.randomUUID().toString()))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
        UUID otherUnit = TenantFixtures.ensureOrgUnit(company.tenant(), UUID.randomUUID());
        mvc.perform(postJson(
                                RECEIPTS,
                                receipt(company, "2026-05-10", "100000")
                                        .replace(company.orgUnit().toString(), otherUnit.toString()))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
        mvc.perform(get(RECEIPTS)
                        .param("from", "2026-12-01")
                        .param("to", "2026-01-01")
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson(RECEIPTS, receipt(company, "2026-05-10", "100000"))
                        .with(authentication(
                                TestPrincipals.user(company.tenant(), UUID.randomUUID(), "finance.receipt:read"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void aDraftIsEditedReturnedAndDeleted() throws Exception {
        Company company = company(true);
        String id = idOf(mvc.perform(postJson(RECEIPTS, receipt(company, "2026-05-10", "100000"))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        mvc.perform(put(RECEIPTS + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt(company, "2026-05-11", "250000", allocation(UUID.randomUUID(), "250000")))
                        .with(company.asMaker()))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(put(RECEIPTS + "/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt(company, "2026-05-11", "250000", allocation(UUID.randomUUID(), "250000")))
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value("250000"))
                .andExpect(jsonPath("$.unallocatedAmount").value("0"))
                .andExpect(jsonPath("$.lines.length()").value(1));
        mvc.perform(put(RECEIPTS + "/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt(company, "2026-05-11", "250000"))
                        .with(company.asMaker()))
                .andExpect(status().isConflict());

        String etag = mvc.perform(get(RECEIPTS + "/" + id).with(company.asMaker()))
                .andReturn()
                .getResponse()
                .getHeader("ETag");
        mvc.perform(postJson(RECEIPTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk());
        String submitted = mvc.perform(get(RECEIPTS + "/" + id).with(company.asMaker()))
                .andReturn()
                .getResponse()
                .getHeader("ETag");
        assertThat(submitted).isNotEqualTo(etag);
        mvc.perform(postJson(RECEIPTS + "/" + id + "/return", "{}")
                        .header("If-Match", submitted)
                        .with(company.asApprover()))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson(RECEIPTS + "/" + id + "/return", "{\"comment\":\"Thiếu chứng từ\"}")
                        .header("If-Match", submitted)
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"));
        mvc.perform(get(RECEIPTS + "/" + id + "/history").with(company.asMaker()))
                .andExpect(status().isOk());
        String returned = mvc.perform(get(RECEIPTS + "/" + id).with(company.asMaker()))
                .andReturn()
                .getResponse()
                .getHeader("ETag");
        mvc.perform(delete(RECEIPTS + "/" + id).header("If-Match", returned).with(company.asMaker()))
                .andExpect(status().isNoContent());
        mvc.perform(get(RECEIPTS + "/" + id).with(company.asMaker())).andExpect(status().isNotFound());
    }

    @Test
    void cashAccountsAreOpenedEditedAndOnlyDeactivatedWhenNoReceiptIsPending() throws Exception {
        Company company = company(true);

        mvc.perform(postJson(CASH, cashBody(company, "TM-02", "CASH", "111", null, null))
                        .with(company.asCashManager()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""));
        mvc.perform(postJson(CASH, cashBody(company, "tm-02", "CASH", "111", null, null))
                        .with(company.asCashManager()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-CODE-TAKEN"));
        mvc.perform(postJson(CASH, cashBody(company, "NH-02", "BANK", "112", null, null))
                        .with(company.asCashManager()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(postJson(CASH, cashBody(company, "NH-03", "BANK", "111", "Vietcombank", "0011001234567"))
                        .with(company.asCashManager()))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson(CASH, cashBody(company, "TM-03", "CASH", "111", "Vietcombank", "123"))
                        .with(company.asCashManager()))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson(CASH, cashBody(company, "NH-04", "BANK", "112", "Vietcombank", "0011001234567"))
                        .with(company.asCashManager()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.bankAccountNo").value("0011001234567"));
        mvc.perform(get(CASH).param("status", "ACTIVE").with(company.asCashManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(3));

        String receipt = idOf(mvc.perform(postJson(RECEIPTS, receipt(company, "2026-05-10", "100000"))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        String deactivate = "{\"name\":\"Quỹ tiền mặt\",\"status\":\"INACTIVE\"}";
        mvc.perform(put(CASH + "/" + company.cash())
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(deactivate)
                        .with(company.asCashManager()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-IN-USE"));
        mvc.perform(delete(RECEIPTS + "/" + receipt).header("If-Match", "\"0\"").with(company.asMaker()))
                .andExpect(status().isNoContent());
        mvc.perform(put(CASH + "/" + company.cash())
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(deactivate)
                        .with(company.asCashManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));
        mvc.perform(postJson(RECEIPTS, receipt(company, "2026-05-10", "100000")).with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
    }

    @Test
    void concurrentCashAccountsWithTheSameCodeNeverBothSucceed() throws Exception {
        Company company = company(true);
        RequestPostProcessor manager = company.asCashManager();
        String body = cashBody(company, "TM-RACE", "CASH", "111", null, null);

        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> mvc.perform(postJson(CASH, body).with(manager))
                        .andReturn()
                        .getResponse());

        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getStatus())
                .containsExactlyInAnyOrder(201, 409);
    }

    @Test
    void cashAccountsAndReceiptsAreAnnouncedToTheChangeFeed() throws Exception {
        Company company = company(true);
        String receiptId = approvedReceipt(company, "2026-05-10", "100000");

        assertThat(count(
                        company,
                        "select count(*) from plt.change_feed where topic = 'fin.cash_account' and entity_id = '"
                                + company.cash() + "'"))
                .isEqualTo(1);
        // tạo, trình, duyệt: ba lần ghi ở ba transaction nên ba dòng; trạng thái POSTED do bộ hạch toán báo thêm một
        // lần
        assertThat(count(
                        company,
                        "select count(*) from plt.change_feed where topic = 'fin.receipt' and entity_id = '" + receiptId
                                + "'"))
                .isGreaterThanOrEqualTo(3);
    }

    @Test
    void creatingAReceiptAndDeactivatingItsCashAccountAtTheSameTimeNeverBothSucceed() throws Exception {
        Company company = company(true);
        RequestPostProcessor maker = company.asMaker();
        RequestPostProcessor manager = company.asCashManager();
        String receiptBody = receipt(company, "2026-05-10", "100000");
        String deactivate = "{\"name\":\"Quỹ tiền mặt\",\"status\":\"INACTIVE\"}";
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();

        var outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            if (next.getAndIncrement() == 0) {
                return mvc.perform(postJson(RECEIPTS, receiptBody).with(maker))
                        .andReturn()
                        .getResponse();
            }
            return mvc.perform(put(CASH + "/" + company.cash())
                            .header("If-Match", "\"0\"")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(deactivate)
                            .with(manager))
                    .andReturn()
                    .getResponse();
        });

        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        List<Integer> statuses = outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()).getStatus())
                .toList();
        // Thứ tự luồng không cố định: hoặc phiếu vào trước (201, quỹ còn phiếu nên 409), hoặc quỹ ngừng dùng trước
        // (422, 200).
        List<Integer> sorted = statuses.stream().sorted().toList();
        assertThat(sorted).as("trạng thái hai request %s", statuses).isIn(List.of(201, 409), List.of(200, 422));
    }

    @Test
    void otherTenantsCannotSeeOrTouchCashAccountsAndReceipts() throws Exception {
        Company company = company(true);
        String id = idOf(mvc.perform(postJson(RECEIPTS, receipt(company, "2026-05-10", "100000"))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "select count(*) from fin.receipt where id = '" + id + "'"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "select count(*) from fin.cash_account where id = '" + company.cash() + "'"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "insert into fin.receipt_line (id, tenant_id, receipt_id, line_no, settle_doc_type,"
                                + " settle_doc_id, amount, version, created_at, created_by, updated_at, updated_by)"
                                + " values (gen_random_uuid(), '" + company.tenant() + "', '" + id
                                + "', 9, 'JOURNAL_VOUCHER', gen_random_uuid(), 1, 0, now(), gen_random_uuid(), now(),"
                                + " gen_random_uuid())"))
                .isEqualTo("42501");
        mvc.perform(get(RECEIPTS + "/" + id)
                        .with(authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), MAKER))))
                .andExpect(status().isNotFound());
    }

    // ---- hỗ trợ ----

    /** Tenant mới có kỳ kế toán 2026, khách hàng đã duyệt, một quỹ tiền mặt 111; {@code withRules} nạp quy tắc mặc định. */
    private Company company(boolean withRules) throws Exception {
        Company empty = anEmptyTenant();
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2026}")
                        .with(authentication(
                                TestPrincipals.user(empty.tenant(), UUID.randomUUID(), "accounting.period:create"))))
                .andExpect(status().isCreated());
        UUID customer = customer(empty);
        String cashId = idOf(mvc.perform(postJson(CASH, cashBody(empty, "TM-01", "CASH", "111", null, null))
                        .with(empty.asCashManager()))
                .andExpect(status().isCreated())
                .andReturn());
        if (withRules) {
            runInitializers(empty);
        }
        return new Company(
                empty.tenant(), empty.orgUnit(), empty.maker(), empty.approver(), customer, UUID.fromString(cashId));
    }

    private void runInitializers(Company company) {
        inTenant(company.tenant(), () -> {
            initializers.forEach(TenantInitializer::initializeCurrentTenant);
            return Boolean.TRUE;
        });
    }

    private Company anEmptyTenant() {
        UUID tenant = TenantFixtures.newTenant();
        return new Company(
                tenant,
                TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID()),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new UUID(0, 0),
                new UUID(0, 0));
    }

    private UUID customer(Company company) throws Exception {
        String id = idOf(mvc.perform(postJson(
                                "/api/customers",
                                "{\"code\":\"KH-T\",\"name\":\"Công ty KH-T\",\"taxCode\":\"0109990002\","
                                        + "\"paymentTermDays\":30}")
                        .with(authentication(TestPrincipals.user(company.tenant(), UUID.randomUUID(), PARTNER_MAKER))))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson("/api/customers/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(
                                TestPrincipals.user(company.tenant(), UUID.randomUUID(), PARTNER_APPROVER))))
                .andExpect(status().isOk());
        return UUID.fromString(id);
    }

    private String approvedReceipt(Company company, String date, String amount) throws Exception {
        String id = idOf(
                mvc.perform(postJson(RECEIPTS, receipt(company, date, amount)).with(company.asMaker()))
                        .andExpect(status().isCreated())
                        .andReturn());
        mvc.perform(postJson(RECEIPTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk());
        mvc.perform(postJson(RECEIPTS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        return id;
    }

    private static String receipt(Company company, String date, String amount, String... lines) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"" + date + "\",\"cashAccountId\":\""
                + company.cash() + "\",\"customerId\":\"" + company.customer()
                + "\",\"payerName\":\"Nguyễn Văn A\",\"amount\":\"" + amount
                + "\",\"description\":\"Thu tiền hàng\",\"lines\":[" + String.join(",", lines) + "]}";
    }

    private static String allocation(UUID voucher, String amount) {
        return "{\"settleDocType\":\"" + VOUCHER + "\",\"settleDocId\":\"" + voucher + "\",\"amount\":\"" + amount
                + "\"}";
    }

    private static String cashBody(
            Company company, String code, String kind, String ledger, String bankName, String bankAccountNo) {
        return "{\"code\":\"" + code + "\",\"name\":\"Quỹ " + code + "\",\"kind\":\"" + kind
                + "\",\"ledgerAccountCode\":\"" + ledger + "\",\"orgUnitId\":\"" + company.orgUnit() + "\""
                + (bankName == null ? "" : ",\"bankName\":\"" + bankName + "\"")
                + (bankAccountNo == null ? "" : ",\"bankAccountNo\":\"" + bankAccountNo + "\"") + "}";
    }

    private void postReceivable(Company company, UUID voucher, String amount) {
        inTenant(
                company.tenant(),
                () -> ledger.post(new LedgerPosting(
                        company.orgUnit(),
                        LocalDate.parse("2026-04-05"),
                        LedgerSource.MANUAL,
                        VOUCHER,
                        voucher,
                        null,
                        null,
                        null,
                        "Công nợ nhập tay",
                        List.of(
                                new LedgerLine(
                                        "131",
                                        new BigDecimal(amount),
                                        BigDecimal.ZERO,
                                        null,
                                        PartnerType.CUSTOMER,
                                        company.customer(),
                                        null),
                                new LedgerLine(
                                        "511", BigDecimal.ZERO, new BigDecimal(amount), null, null, null, null)))));
    }

    private String idOf(MvcResult result) throws Exception {
        JsonNode node = json.readTree(result.getResponse().getContentAsString());
        return node.get("id").asString();
    }

    private UUID itemId(Company company, String docType, UUID docId) {
        return inTenant(
                company.tenant(),
                () -> jdbc.sql("select id from acc.open_item where source_doc_type = :t and source_doc_id = :d")
                        .param("t", docType)
                        .param("d", docId)
                        .query(UUID.class)
                        .single());
    }

    private BigDecimal openAmount(Company company, UUID item) {
        return inTenant(
                company.tenant(),
                () -> jdbc.sql("select open_amount from acc.open_item where id = :id")
                        .param("id", item)
                        .query(BigDecimal.class)
                        .single());
    }

    private List<Map<String, Object>> entryLines(Company company, UUID receipt) {
        return inTenant(
                company.tenant(),
                () -> jdbc.sql("""
                                select jl.account_code, jl.system_code, jl.partner_id, jl.debit, jl.credit
                                from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                                where je.source_doc_type = 'RECEIPT' and je.source_doc_id = :r
                                order by jl.line_no
                                """).param("r", receipt).query().listOfRows());
    }

    private String postingEventStatus(Company company, UUID receipt) {
        return inTenant(
                company.tenant(),
                () -> jdbc.sql("select status || coalesce(' ' || error_code || ': ' || error_detail, '')"
                                + " from acc.posting_event where document_id = :d")
                        .param("d", receipt)
                        .query(String.class)
                        .single());
    }

    private long count(Company company, String sql) {
        return inTenant(company.tenant(), () -> jdbc.sql(sql).query(Long.class).single());
    }

    private <T> T inTenant(UUID tenant, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(tenant, () -> tx.execute(status -> action.get())));
    }
}
