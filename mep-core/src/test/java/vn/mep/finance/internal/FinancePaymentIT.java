package vn.mep.finance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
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
import org.springframework.test.web.servlet.ResultActions;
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
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Phiếu chi FIN-PAY và tài khoản ngân hàng nhà cung cấp (ADR 0036, mục 4.2, 6 và 10.3 của đặc tả) trên PostgreSQL thật: lập
 * (đề nghị chi), trình, duyệt bởi người khác → sự kiện vào outbox → worker chạy handler kế toán → bút toán Nợ 331 / Có tài khoản
 * quỹ, đóng khoản công nợ được chỉ đích danh, phần dư thành tiền ứng trước, phiếu sang {@code POSTED}. Cùng quy tắc "thanh toán
 * trong 7 ngày sau khi đổi tài khoản nhận cần thêm một cấp duyệt", bản chụp tài khoản nhận, tách tiền mặt và ngân hàng, cách ly
 * tenant và change feed.
 */
@MepWorkerIntegrationTest
class FinancePaymentIT {

    private static final String PAYMENTS = "/api/payments";
    private static final String CASH = "/api/cash-accounts";
    private static final String VOUCHER = "JOURNAL_VOUCHER";
    private static final Instant NOW = Instant.parse("2026-06-01T03:00:00Z");
    private static final Instant LONG_AGO = Instant.parse("2026-04-01T03:00:00Z");

    private static final String[] CASH_MANAGER = {
        "finance.cash-account:read", "finance.cash-account:create", "finance.cash-account:update"
    };
    private static final String[] MAKER = {"finance.payment:read", "finance.payment:create"};
    private static final String[] APPROVER = {"finance.payment:read", "finance.payment:approve"};
    private static final String[] BANK_MANAGER = {
        "masterdata.supplier-bank-account:read", "masterdata.supplier-bank-account:update"
    };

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

    private record Company(
            UUID tenant,
            UUID orgUnit,
            UUID maker,
            UUID approver,
            UUID secondApprover,
            UUID supplier,
            UUID bankCash,
            UUID cashBox,
            UUID bankAccount) {

        RequestPostProcessor asCashManager() {
            return authentication(TestPrincipals.user(tenant, maker, CASH_MANAGER));
        }

        RequestPostProcessor asBankManager() {
            return authentication(TestPrincipals.user(tenant, maker, BANK_MANAGER));
        }

        RequestPostProcessor asMaker() {
            return authentication(TestPrincipals.user(tenant, maker, MAKER));
        }

        RequestPostProcessor asApprover() {
            return authentication(TestPrincipals.user(tenant, approver, APPROVER));
        }

        RequestPostProcessor asSecondApprover() {
            return authentication(TestPrincipals.user(tenant, secondApprover, APPROVER));
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(NOW);
    }

    @Test
    void anApprovedPaymentPostsPayableAgainstBankClosesTheNamedVoucherAndKeepsTheRestAsPrepayment() throws Exception {
        Company company = company(true, LONG_AGO);
        UUID voucher = UUID.randomUUID();
        postPayable(company, voucher, "1000000");
        UUID item = itemId(company, VOUCHER, voucher);

        MvcResult created = mvc.perform(postJson(
                                PAYMENTS,
                                payment(
                                        company,
                                        company.bankCash(),
                                        company.bankAccount(),
                                        "1500000",
                                        allocation(voucher, "1000000")))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.amount").value("1500000"))
                .andExpect(jsonPath("$.unallocatedAmount").value("500000"))
                .andExpect(jsonPath("$.payeeBankName").value("Vietcombank"))
                .andExpect(jsonPath("$.payeeAccountNoMasked").value("****4567"))
                .andReturn();
        String id = idOf(created);
        assertThat(created.getResponse().getContentAsString())
                .as("số tài khoản đầy đủ không lộ qua phiếu chi (quyền nhạy cảm nằm ở API tài khoản ngân hàng)")
                .doesNotContain("0011001234567");

        mvc.perform(postJson(PAYMENTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.extraApprovalLevels").value(0));
        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(company, id))
                        .with(authentication(TestPrincipals.user(company.tenant(), company.maker(), APPROVER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));
        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(company, id))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.docNo").value("PC-2026-000001"));

        processor.processBatch();

        assertThat(postingEventStatus(company, UUID.fromString(id))).isEqualTo("POSTED");
        mvc.perform(get(PAYMENTS + "/" + id).with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
        List<Map<String, Object>> lines = entryLines(company, UUID.fromString(id));
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).containsEntry("system_code", "331").containsEntry("partner_id", company.supplier());
        assertThat((BigDecimal) lines.get(0).get("debit")).isEqualByComparingTo("1000000");
        assertThat(lines.get(1)).containsEntry("system_code", "331").containsEntry("partner_id", company.supplier());
        assertThat((BigDecimal) lines.get(1).get("debit")).isEqualByComparingTo("500000");
        assertThat(lines.get(2)).containsEntry("account_code", "112");
        assertThat((BigDecimal) lines.get(2).get("credit")).isEqualByComparingTo("1500000");

        assertThat(openAmount(company, item))
                .as("hóa đơn được chỉ đích danh đã đóng")
                .isEqualByComparingTo("0");
        List<Map<String, Object>> prepayments = inTenant(
                company.tenant(),
                () -> jdbc.sql("select side, open_amount from acc.open_item where source_doc_type = 'PAYMENT'"
                                + " and source_doc_id = :d and open_amount > 0")
                        .param("d", UUID.fromString(id))
                        .query()
                        .listOfRows());
        assertThat(prepayments).as("phần chưa phân bổ nằm lại bên Nợ 331").hasSize(1);
        assertThat(prepayments.get(0)).containsEntry("side", "DEBIT");
        assertThat((BigDecimal) prepayments.get(0).get("open_amount")).isEqualByComparingTo("500000");

        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        company.tenant(),
                        "update fin.payment_line set amount = 1 where payment_id = '" + id + "'"))
                .as("dòng của phiếu đã ghi sổ không sửa được")
                .isEqualTo("MEP02");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, company.tenant(), "delete from fin.payment where id = '" + id + "'"))
                .isEqualTo("MEP01");
    }

    @Test
    void approvingNeedsTwoFactorLoginAndStepsUpWithoutIt() throws Exception {
        Company company = company(true, LONG_AGO);
        String id = idOf(mvc.perform(postJson(PAYMENTS, payment(company, company.cashBox(), null, "300000"))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(PAYMENTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk());

        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(company, id))
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(company.tenant(), company.approver(), APPROVER))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(company, id))
                        .with(authentication(TestPrincipals.userWithoutMfa(
                                company.tenant(), company.approver(), "finance.payment:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(PAYMENTS + "/" + id).with(company.asApprover()))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
    }

    @Test
    void aCashPaymentNeedsNoReceivingAccountAndNoExtraLevel() throws Exception {
        Company company = company(true, NOW);

        String id = idOf(mvc.perform(postJson(PAYMENTS, payment(company, company.cashBox(), null, "700000"))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.supplierBankAccountId").doesNotExist())
                .andReturn());
        mvc.perform(postJson(PAYMENTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extraApprovalLevels").value(0));
        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(company, id))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        processor.processBatch();

        assertThat(postingEventStatus(company, UUID.fromString(id))).isEqualTo("POSTED");
        List<Map<String, Object>> lines = entryLines(company, UUID.fromString(id));
        assertThat(lines).hasSize(2);
        assertThat(lines.get(1)).containsEntry("account_code", "111");
    }

    @Test
    void aPaymentToAnAccountChangedWithinSevenDaysNeedsASecondApproverWhoIsAnotherPerson() throws Exception {
        Company company = company(true, NOW.minusSeconds(3L * 24 * 3600));
        String id = idOf(mvc.perform(
                        postJson(PAYMENTS, payment(company, company.bankCash(), company.bankAccount(), "900000"))
                                .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        mvc.perform(postJson(PAYMENTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extraApprovalLevels").value(1));
        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(company, id))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        processor.processBatch();
        assertThat(count(company, "select count(*) from acc.posting_event where document_id = '" + id + "'"))
                .as("chưa đủ cấp nên chưa có sự kiện hạch toán")
                .isZero();

        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(company, id))
                        .with(company.asApprover()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SEPARATION-VIOLATION"));
        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(company, id))
                        .with(company.asSecondApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.docNo").value("PC-2026-000001"));

        processor.processBatch();

        assertThat(postingEventStatus(company, UUID.fromString(id))).isEqualTo("POSTED");
    }

    @Test
    void aPaymentToAnAccountChangedExactlySevenDaysAgoIsNotExtraGuarded() throws Exception {
        Company company = company(true, NOW.minusSeconds(7L * 24 * 3600));
        String id = idOf(mvc.perform(
                        postJson(PAYMENTS, payment(company, company.bankCash(), company.bankAccount(), "900000"))
                                .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        mvc.perform(postJson(PAYMENTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extraApprovalLevels").value(0));
    }

    @Test
    void changingTheReceivingAccountAfterThePaymentWasDraftedBlocksSubmitAndApproveUntilItIsDraftedAgain()
            throws Exception {
        Company company = company(true, LONG_AGO);
        String body = payment(company, company.bankCash(), company.bankAccount(), "900000");
        String id = idOf(mvc.perform(postJson(PAYMENTS, body).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        changeAccountNumber(company, "0099887766");

        mvc.perform(postJson(PAYMENTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-PAYEE-CHANGED"));
        mvc.perform(put(PAYMENTS + "/" + id)
                        .header("If-Match", etag(company, id))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payeeAccountNoMasked").value("****7766"));
        mvc.perform(postJson(PAYMENTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extraApprovalLevels").value(1));

        changeAccountNumber(company, "0011223344");

        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(company, id))
                        .with(company.asApprover()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-FIN-PAYEE-CHANGED"));
        mvc.perform(get(PAYMENTS + "/" + id).with(company.asApprover()))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        mvc.perform(postJson(PAYMENTS + "/" + id + "/return", "{\"comment\":\"Tài khoản nhận đã đổi\"}")
                        .header("If-Match", etag(company, id))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void theReceivingAccountMustMatchTheKindOfTheCashAccountAndTheSupplier() throws Exception {
        Company company = company(true, LONG_AGO);
        UUID otherSupplier = supplier(company, "NCC-2", "0109990004");
        String foreignAccount = bankAccount(company, otherSupplier, "0000111122223333", LONG_AGO);

        mvc.perform(postJson(PAYMENTS, payment(company, company.bankCash(), null, "100000"))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("supplierBankAccountId"));
        mvc.perform(postJson(PAYMENTS, payment(company, company.cashBox(), company.bankAccount(), "100000"))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
        mvc.perform(postJson(PAYMENTS, payment(company, company.bankCash(), UUID.fromString(foreignAccount), "100000"))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));

        deactivateAccount(company);
        mvc.perform(postJson(PAYMENTS, payment(company, company.bankCash(), company.bankAccount(), "100000"))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
    }

    @Test
    void withoutADefaultRuleTheEventLandsInTheAccountantQueueAndThePaymentStaysApproved() throws Exception {
        Company company = company(false, LONG_AGO);
        String id = approvedCashPayment(company, "700000");

        processor.processBatch();

        assertThat(postingEventStatus(company, UUID.fromString(id))).startsWith("ERROR MEP-ACC-POSTING-RULE-NOT-FOUND");
        mvc.perform(get(PAYMENTS + "/" + id).with(company.asApprover()))
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void tenantInitializersAddTheDefaultPaymentRuleOnceAlongsideTheReceiptRule() {
        Company company = anEmptyTenant();
        for (int i = 0; i < 2; i++) {
            runInitializers(company);
        }

        assertThat(count(company, "select count(*) from acc.posting_rule where event_code = 'FIN-PAY'"))
                .isEqualTo(1);
        assertThat(count(
                        company,
                        "select count(*) from acc.posting_rule_line l join acc.posting_rule r on r.id = l.posting_rule_id"
                                + " where r.event_code = 'FIN-PAY'"))
                // Có quỹ, Nợ 331 phần ứng trước, Nợ 331 theo phiếu kế toán, Nợ 331 theo hóa đơn mua, Nợ 331 theo từng
                // khoản mở.
                .isEqualTo(5);
        assertThat(count(company, "select count(*) from acc.posting_rule where event_code = 'FIN-RCV'"))
                .isEqualTo(1);
    }

    @Test
    void referencesAndAllocationsAreValidated() throws Exception {
        Company company = company(true, LONG_AGO);
        UUID voucher = UUID.randomUUID();

        mvc.perform(postJson(
                                PAYMENTS,
                                payment(company, company.cashBox(), null, "100000", allocation(voucher, "150000")))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-PAYMENT-INVALID"));
        mvc.perform(postJson(
                                PAYMENTS,
                                payment(
                                        company,
                                        company.cashBox(),
                                        null,
                                        "100000",
                                        allocation(voucher, "50000"),
                                        allocation(voucher, "50000")))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(postJson(PAYMENTS, payment(company, company.cashBox(), null, "100000.5"))
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson(
                                PAYMENTS,
                                payment(company, company.cashBox(), null, "100000")
                                        .replace(
                                                company.supplier().toString(),
                                                UUID.randomUUID().toString()))
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-FIN-REFERENCE-INVALID"));
        mvc.perform(postJson(PAYMENTS, payment(company, company.cashBox(), null, "100000"))
                        .with(authentication(
                                TestPrincipals.user(company.tenant(), UUID.randomUUID(), "finance.payment:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(PAYMENTS, payment(company, company.cashBox(), null, "100000"))
                        .with(authentication(TestPrincipals.user(
                                company.tenant(),
                                UUID.randomUUID(),
                                "finance.receipt:create",
                                "finance.receipt:read"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void supplierBankAccountsNeedTheirOwnSensitivePermissionsAndTrackWhenTheDetailsChange() throws Exception {
        Company company = company(true, LONG_AGO);
        String base = "/api/suppliers/" + company.supplier() + "/bank-accounts";

        mvc.perform(get(base)
                        .with(authentication(
                                TestPrincipals.user(company.tenant(), UUID.randomUUID(), "finance.payment:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(base, accountBody("Vietcombank", "0011001234567", "CONG TY NCC"))
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "masterdata.supplier-bank-account:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(base, accountBody("BIDV", "0011001234567", "CONG TY NCC"))
                        .with(company.asBankManager()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-CODE-TAKEN"));

        clock.setInstant(NOW);
        String etag = mvc.perform(get(base + "/" + company.bankAccount()).with(company.asBankManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountNo").value("0011001234567"))
                .andReturn()
                .getResponse()
                .getHeader("ETag");
        Instant before = changedAt(company);
        assertThat(before).isEqualTo(LONG_AGO);

        // ngừng dùng giữ nguyên ngân hàng, số và chủ tài khoản nên không đặt lại mốc đổi
        mvc.perform(put(base + "/" + company.bankAccount())
                        .header("If-Match", etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(accountBody("Vietcombank", "0011001234567", "CONG TY NCC", "INACTIVE"))
                        .with(company.asBankManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));
        assertThat(changedAt(company)).as("ngừng dùng không đặt lại mốc đổi").isEqualTo(before);

        String etag2 = mvc.perform(get(base + "/" + company.bankAccount()).with(company.asBankManager()))
                .andReturn()
                .getResponse()
                .getHeader("ETag");
        mvc.perform(put(base + "/" + company.bankAccount())
                        .header("If-Match", etag2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(accountBody("Vietcombank", "0011001230000", "CONG TY NCC", "ACTIVE"))
                        .with(company.asBankManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.detailsChangedAt").value("2026-06-01T03:00:00Z"));
        mvc.perform(put(base + "/" + company.bankAccount())
                        .header("If-Match", etag2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(accountBody("Vietcombank", "0011001230000", "CONG TY NCC", "ACTIVE"))
                        .with(company.asBankManager()))
                .andExpect(status().isConflict());
        mvc.perform(get(base).with(company.asBankManager()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1));
    }

    @Test
    void customerBankAccountsAreAddedAndDeduplicated() throws Exception {
        Company company = company(true, LONG_AGO);
        String customerId = idOf(mvc.perform(postJson(
                                "/api/customers",
                                "{\"code\":\"KH-B\",\"name\":\"Công ty KH-B\",\"taxCode\":\"0109990009\","
                                        + "\"paymentTermDays\":30}")
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "masterdata.customer:create"))))
                .andExpect(status().isCreated())
                .andReturn());
        String base = "/api/customers/" + customerId + "/bank-accounts";
        RequestPostProcessor accountant = authentication(TestPrincipals.user(
                company.tenant(),
                UUID.randomUUID(),
                "masterdata.customer-bank-account:read",
                "masterdata.customer-bank-account:update"));

        mvc.perform(postJson(base, accountBody("ACB", "123456789", "CONG TY KH-B"))
                        .with(accountant))
                .andExpect(status().isCreated());
        mvc.perform(postJson(base, accountBody("ACB", "123456789", "CONG TY KH-B"))
                        .with(accountant))
                .andExpect(status().isConflict());
        mvc.perform(get(base).with(accountant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(get(base)
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "masterdata.supplier-bank-account:read"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void paymentsAndBankAccountsAreAnnouncedToTheChangeFeed() throws Exception {
        Company company = company(true, LONG_AGO);
        String id = approvedCashPayment(company, "100000");

        assertThat(count(
                        company,
                        "select count(*) from plt.change_feed where topic = 'md.supplier_bank_account' and entity_id = '"
                                + company.bankAccount() + "'"))
                .isEqualTo(1);
        assertThat(count(
                        company,
                        "select count(*) from plt.change_feed where topic = 'fin.payment' and entity_id = '" + id
                                + "'"))
                .isGreaterThanOrEqualTo(3);
    }

    @Test
    void otherTenantsCannotSeeOrTouchPaymentsAndBankAccounts() throws Exception {
        Company company = company(true, LONG_AGO);
        String id = idOf(mvc.perform(postJson(PAYMENTS, payment(company, company.cashBox(), null, "100000"))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "select count(*) from fin.payment where id = '" + id + "'"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "select count(*) from md.supplier_bank_account where id = '" + company.bankAccount() + "'"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "insert into md.supplier_bank_account (id, tenant_id, supplier_id, bank_name, account_no,"
                                + " account_holder, status, details_changed_at, version, created_at, created_by,"
                                + " updated_at, updated_by) values (gen_random_uuid(), '" + company.tenant() + "', '"
                                + company.supplier() + "', 'X', '1', 'X', 'ACTIVE', now(), 0, now(), gen_random_uuid(),"
                                + " now(), gen_random_uuid())"))
                .isEqualTo("42501");
        mvc.perform(get(PAYMENTS + "/" + id)
                        .with(authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), MAKER))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/suppliers/" + company.supplier() + "/bank-accounts")
                        .with(authentication(
                                TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), BANK_MANAGER))))
                .andExpect(status().isNotFound());
    }

    // ---- hỗ trợ ----

    /**
     * Tenant mới có kỳ kế toán 2026, nhà cung cấp đã duyệt, quỹ tiền mặt 111 và quỹ ngân hàng 112, tài khoản ngân hàng của nhà
     * cung cấp tạo lúc {@code accountCreatedAt}; {@code withRules} nạp quy tắc mặc định.
     */
    private Company company(boolean withRules, Instant accountCreatedAt) throws Exception {
        Company empty = anEmptyTenant();
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2026}")
                        .with(authentication(
                                TestPrincipals.user(empty.tenant(), UUID.randomUUID(), "accounting.period:create"))))
                .andExpect(status().isCreated());
        UUID supplier = supplier(empty, "NCC-1", "0109990003");
        String bankCash = idOf(mvc.perform(postJson(CASH, cashBody(empty, "NH-01", "BANK", "112", "BIDV", "1234567890"))
                        .with(empty.asCashManager()))
                .andExpect(status().isCreated())
                .andReturn());
        String cashBox = idOf(mvc.perform(postJson(CASH, cashBody(empty, "TM-01", "CASH", "111", null, null))
                        .with(empty.asCashManager()))
                .andExpect(status().isCreated())
                .andReturn());
        String account = bankAccount(empty, supplier, "0011001234567", accountCreatedAt);
        if (withRules) {
            runInitializers(empty);
        }
        return new Company(
                empty.tenant(),
                empty.orgUnit(),
                empty.maker(),
                empty.approver(),
                empty.secondApprover(),
                supplier,
                UUID.fromString(bankCash),
                UUID.fromString(cashBox),
                UUID.fromString(account));
    }

    private void runInitializers(Company company) {
        inTenant(company.tenant(), () -> {
            initializers.forEach(TenantInitializer::initializeCurrentTenant);
            return Boolean.TRUE;
        });
    }

    private Company anEmptyTenant() {
        UUID tenant = TenantFixtures.newTenant();
        UUID none = new UUID(0, 0);
        return new Company(
                tenant,
                TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID()),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                none,
                none,
                none,
                none);
    }

    private UUID supplier(Company company, String code, String taxCode) throws Exception {
        String id = idOf(mvc.perform(postJson(
                                "/api/suppliers",
                                "{\"code\":\"" + code + "\",\"name\":\"Nhà cung cấp " + code + "\",\"taxCode\":\""
                                        + taxCode + "\",\"paymentTermDays\":30}")
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "masterdata.supplier:create"))))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson("/api/suppliers/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "masterdata.supplier:approve"))))
                .andExpect(status().isOk());
        return UUID.fromString(id);
    }

    /** Thêm tài khoản ngân hàng cho nhà cung cấp tại thời điểm {@code at} (đặt đồng hồ rồi trả về giờ chuẩn). */
    private String bankAccount(Company company, UUID supplier, String accountNo, Instant at) throws Exception {
        clock.setInstant(at);
        try {
            return idOf(mvc.perform(postJson(
                                    "/api/suppliers/" + supplier + "/bank-accounts",
                                    accountBody("Vietcombank", accountNo, "CONG TY NCC"))
                            .with(company.asBankManager()))
                    .andExpect(status().isCreated())
                    .andReturn());
        } finally {
            clock.setInstant(NOW);
        }
    }

    private void changeAccountNumber(Company company, String accountNo) throws Exception {
        String base = "/api/suppliers/" + company.supplier() + "/bank-accounts/" + company.bankAccount();
        String etag = mvc.perform(get(base).with(company.asBankManager()))
                .andReturn()
                .getResponse()
                .getHeader("ETag");
        mvc.perform(put(base)
                        .header("If-Match", etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(accountBody("Vietcombank", accountNo, "CONG TY NCC", "ACTIVE"))
                        .with(company.asBankManager()))
                .andExpect(status().isOk());
    }

    private void deactivateAccount(Company company) throws Exception {
        String base = "/api/suppliers/" + company.supplier() + "/bank-accounts/" + company.bankAccount();
        String etag = mvc.perform(get(base).with(company.asBankManager()))
                .andReturn()
                .getResponse()
                .getHeader("ETag");
        mvc.perform(put(base)
                        .header("If-Match", etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(accountBody("Vietcombank", "0011001234567", "CONG TY NCC", "INACTIVE"))
                        .with(company.asBankManager()))
                .andExpect(status().isOk());
    }

    private Instant changedAt(Company company) {
        return inTenant(
                company.tenant(),
                () -> jdbc.sql("select details_changed_at from md.supplier_bank_account where id = :id")
                        .param("id", company.bankAccount())
                        .query(java.sql.Timestamp.class)
                        .single()
                        .toInstant());
    }

    private String approvedCashPayment(Company company, String amount) throws Exception {
        String id = idOf(mvc.perform(postJson(PAYMENTS, payment(company, company.cashBox(), null, amount))
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(PAYMENTS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk());
        mvc.perform(postJson(PAYMENTS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(company, id))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        return id;
    }

    private String etag(Company company, String id) throws Exception {
        ResultActions result = mvc.perform(get(PAYMENTS + "/" + id).with(company.asApprover()));
        return Objects.requireNonNull(result.andReturn().getResponse().getHeader("ETag"));
    }

    private static String payment(Company company, UUID cash, UUID bankAccount, String amount, String... lines) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"2026-05-10\",\"cashAccountId\":\"" + cash
                + "\",\"supplierId\":\"" + company.supplier() + "\",\"payeeName\":\"Trần Văn B\""
                + (bankAccount == null ? "" : ",\"supplierBankAccountId\":\"" + bankAccount + "\"")
                + ",\"amount\":\"" + amount + "\",\"description\":\"Trả tiền hàng\",\"lines\":["
                + String.join(",", lines) + "]}";
    }

    private static String allocation(UUID voucher, String amount) {
        return "{\"settleDocType\":\"" + VOUCHER + "\",\"settleDocId\":\"" + voucher + "\",\"amount\":\"" + amount
                + "\"}";
    }

    private static String accountBody(String bank, String accountNo, String holder) {
        return "{\"bankName\":\"" + bank + "\",\"accountNo\":\"" + accountNo + "\",\"accountHolder\":\"" + holder
                + "\"}";
    }

    private static String accountBody(String bank, String accountNo, String holder, String status) {
        return "{\"bankName\":\"" + bank + "\",\"accountNo\":\"" + accountNo + "\",\"accountHolder\":\"" + holder
                + "\",\"status\":\"" + status + "\"}";
    }

    private static String cashBody(
            Company company, String code, String kind, String ledger, String bankName, String bankAccountNo) {
        return "{\"code\":\"" + code + "\",\"name\":\"Quỹ " + code + "\",\"kind\":\"" + kind
                + "\",\"ledgerAccountCode\":\"" + ledger + "\",\"orgUnitId\":\"" + company.orgUnit() + "\""
                + (bankName == null ? "" : ",\"bankName\":\"" + bankName + "\"")
                + (bankAccountNo == null ? "" : ",\"bankAccountNo\":\"" + bankAccountNo + "\"") + "}";
    }

    /** Công nợ phải trả nhập tay: Có 331 theo nhà cung cấp, Nợ một tài khoản đối ứng bất kỳ. */
    private void postPayable(Company company, UUID voucher, String amount) {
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
                        "Công nợ phải trả nhập tay",
                        List.of(
                                new LedgerLine("511", new BigDecimal(amount), BigDecimal.ZERO, null, null, null, null),
                                new LedgerLine(
                                        "331",
                                        BigDecimal.ZERO,
                                        new BigDecimal(amount),
                                        null,
                                        PartnerType.SUPPLIER,
                                        company.supplier(),
                                        null)))));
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

    private List<Map<String, Object>> entryLines(Company company, UUID payment) {
        return inTenant(
                company.tenant(),
                () -> jdbc.sql("""
                                select jl.account_code, jl.system_code, jl.partner_id, jl.debit, jl.credit
                                from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                                where je.source_doc_type = 'PAYMENT' and je.source_doc_id = :r
                                order by jl.line_no
                                """).param("r", payment).query().listOfRows());
    }

    private String postingEventStatus(Company company, UUID payment) {
        return inTenant(
                company.tenant(),
                () -> jdbc.sql("select status || coalesce(' ' || error_code || ': ' || error_detail, '')"
                                + " from acc.posting_event where document_id = :d")
                        .param("d", payment)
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
