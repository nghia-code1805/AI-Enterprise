package vn.mep.accounting.internal.profit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Chuyển lợi nhuận đầu năm (ADR 0071) trên PostgreSQL thật. Tình huống 38–40 so từng số với {@code docs/phases/bo-sung/data/README.md}: đỏ thì xem
 * lại phép tính của chương trình, không sửa số.
 */
@MepWorkerIntegrationTest
class ProfitTransferIT {

    private static final String TRANSFERS = "/api/profit-transfers";
    private static final String INVALID = "MEP-ACC-PROFIT-TRANSFER-INVALID";
    private static final String STALE = "MEP-ACC-PROFIT-TRANSFER-STALE";
    private static final String PENDING = "MEP-ACC-PERIOD-HAS-PENDING";

    private static final String[] MAKER = {
        "accounting.profit-transfer:read",
        "accounting.profit-transfer:create",
        "accounting.closing:read",
        "accounting.closing:create"
    };
    private static final String[] APPROVER = {
        "accounting.profit-transfer:read",
        "accounting.profit-transfer:approve",
        "accounting.closing:read",
        "accounting.closing:approve"
    };
    private static final String[] CHIEF = {
        "accounting.period:read",
        "accounting.period:create",
        "accounting.period:approve",
        "accounting.period:reopen",
        "accounting.account:read",
        "accounting.account:create",
        "accounting.financial-statement:read"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    @Autowired
    GeneralLedger ledger;

    private record Company(UUID tenant, UUID orgUnit, UUID maker, UUID approver, UUID chief) {

        RequestPostProcessor asMaker() {
            return authentication(TestPrincipals.user(tenant, maker, MAKER));
        }

        RequestPostProcessor asApprover() {
            return authentication(TestPrincipals.user(tenant, approver, APPROVER));
        }

        RequestPostProcessor asChief() {
            return authentication(TestPrincipals.user(tenant, chief, CHIEF));
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2027-02-05T03:00:00Z"));
    }

    // ---- Tình huống tính tay

    @Test
    void profitMovesOnceAndALaterCorrectionOfTheOldYearMovesOnlyTheDifference() throws Exception {
        Company company = company();
        book(company, "2026-12-20", "112", "511", "824000000");
        book(company, "2026-12-31", "82111", "3334", "164000000");
        closingRun(company, 2026, 12);
        for (int month = 1; month <= 12; month++) {
            period(company, 2026, month, "close", "{}").andExpect(status().isOk());
        }
        assertThat(balance(company, "4212", "2026-12-31")).isEqualByComparingTo("-660000000");
        book(company, "2027-01-15", "112", "511", "5000000");
        closingRun(company, 2027, 1);
        assertEquity(company, "660000000", "5000000");

        period(company, 2027, 1, "close", "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(PENDING))
                .andExpect(jsonPath("$.detail").value(containsString("lãi 660000000 đồng ở tài khoản 4212")));
        String transfer = draft(company, 2027);
        mvc.perform(get(TRANSFERS + "/" + transfer).with(company.asMaker()))
                .andExpect(jsonPath("$.docDate").value("2027-01-01"))
                .andExpect(jsonPath("$.targetAccount").value("4211"))
                .andExpect(jsonPath("$.lines.length()").value(1))
                .andExpect(jsonPath("$.lines[0].profit").value("660000000"))
                .andExpect(jsonPath("$.lines[0].transferred").value("0"))
                .andExpect(jsonPath("$.lines[0].amount").value("660000000"));
        submit(company, transfer).andExpect(status().isOk());
        // Chờ duyệt: nêu cả chứng từ đang làm lẫn số còn phải chuyển.
        period(company, 2027, 1, "close", "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail")
                        .value(allOf(
                                containsString("1 chứng từ chuyển lợi nhuận đầu năm chưa ghi sổ"),
                                containsString("lãi 660000000 đồng"))));
        approve(company, transfer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.docNo").value(startsWith("CLN-2027-")));
        assertThat(entry(company, transfer)).containsExactly("4212|660000000|0", "4211|0|660000000");
        assertThat(balance(company, "4212", "2027-01-01")).isEqualByComparingTo("0");
        assertEquity(company, "660000000", "5000000");
        period(company, 2027, 1, "close", "{}").andExpect(status().isOk());

        String reason = "{\"reason\":\"Bổ sung chi phí năm trước\"}";
        period(company, 2027, 1, "reopen", reason).andExpect(status().isOk());
        period(company, 2026, 12, "reopen", reason).andExpect(status().isOk());
        book(company, "2026-12-31", "6428", "112", "10000000");
        book(company, "2026-12-31", "3334", "82111", "2000000");
        create(company, 2027)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(INVALID))
                .andExpect(jsonPath("$.detail").value(containsString("6428, 82111")));
        closingRun(company, 2026, 12);
        period(company, 2026, 12, "close", "{}").andExpect(status().isOk());
        assertEquity(company, "652000000", "5000000");
        period(company, 2027, 1, "close", "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("lỗ 8000000 đồng ở tài khoản 4212")));

        String supplement = draft(company, 2027);
        mvc.perform(get(TRANSFERS + "/" + supplement).with(company.asMaker()))
                .andExpect(jsonPath("$.lines[0].profit").value("652000000"))
                .andExpect(jsonPath("$.lines[0].transferred").value("660000000"))
                .andExpect(jsonPath("$.lines[0].amount").value("-8000000"))
                .andExpect(jsonPath("$.totalAmount").value("8000000"));
        post(company, supplement);
        assertThat(entry(company, supplement)).containsExactly("4211|8000000|0", "4212|0|8000000");
        assertThat(balance(company, "4212", "2027-01-01")).isEqualByComparingTo("0");
        assertThat(balance(company, "4211", "2027-01-01")).isEqualByComparingTo("-652000000");
        assertEquity(company, "652000000", "5000000");
        period(company, 2027, 1, "close", "{}").andExpect(status().isOk());
    }

    @Test
    void aLossMovesTheOtherWay() throws Exception {
        Company company = company();
        book(company, "2026-12-31", "4212", "112", "90000000");
        String transfer = draft(company, 2027);
        post(company, transfer);
        assertThat(entry(company, transfer)).containsExactly("4211|90000000|0", "4212|0|90000000");
    }

    @Test
    void eachDetailAccountMovesByItself() throws Exception {
        Company company = company();
        detailAccount(company, "42121");
        detailAccount(company, "42122");
        book(company, "2026-12-31", "112", "42121", "100000000");
        book(company, "2026-12-31", "42122", "112", "30000000");
        String transfer = draft(company, 2027);
        mvc.perform(get(TRANSFERS + "/" + transfer).with(company.asMaker()))
                .andExpect(jsonPath("$.totalAmount").value("130000000"));
        post(company, transfer);
        assertThat(entry(company, transfer))
                .containsExactly("42121|100000000|0", "4211|0|100000000", "4211|30000000|0", "42122|0|30000000");
    }

    @Test
    void aTransferTheAccountantAlreadyBookedByHandCounts() throws Exception {
        Company company = company();
        book(company, "2026-12-31", "112", "4212", "100000000");
        book(company, "2027-01-05", "4212", "4211", "60000000");
        // Lãi của năm nay kết chuyển vào 4212 không phải số đã chuyển.
        book(company, "2027-01-31", "112", "4212", "7000000");
        String transfer = draft(company, 2027);
        post(company, transfer);
        assertThat(entry(company, transfer)).containsExactly("4212|40000000|0", "4211|0|40000000");
        create(company, 2027)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(INVALID));
    }

    @Test
    void januaryClosesFreelyWhenThereIsNothingToMove() throws Exception {
        Company company = company();
        period(company, 2026, 1, "close", "{}").andExpect(status().isOk());
        Company other = company();
        book(other, "2026-12-31", "112", "4212", "1000000");
        // Chỉ tháng 1 của năm sau bị chặn.
        period(other, 2026, 1, "close", "{}").andExpect(status().isOk());
    }

    // ---- Số đổi giữa chừng

    @Test
    void theLedgerIsReadAgainAtSubmitAndAtEveryApproval() throws Exception {
        Company company = company();
        book(company, "2026-12-31", "112", "4212", "100000000");
        String transfer = draft(company, 2027);
        create(company, 2027).andExpect(status().isUnprocessableContent());
        book(company, "2026-12-31", "112", "4212", "1000000");
        submit(company, transfer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(STALE))
                .andExpect(jsonPath("$.errors[0].message").value(containsString("101000000")));
        recalculate(company, transfer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].amount").value("101000000"));
        submit(company, transfer).andExpect(status().isOk());
        book(company, "2027-01-05", "4212", "4211", "1000000");
        approve(company, transfer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(STALE));
        assertThat(entry(company, transfer)).isEmpty();
        String uri = TRANSFERS + "/" + transfer;
        // Người trả về không duyệt được nữa (tách nhiệm), nên là một người khác người duyệt.
        mvc.perform(postJson(uri + "/return", "{\"comment\":\"Tính lại\"}")
                        .header("If-Match", etag(uri, company))
                        .with(authentication(TestPrincipals.user(company.tenant(), UUID.randomUUID(), APPROVER))))
                .andExpect(status().isOk());
        recalculate(company, transfer).andExpect(jsonPath("$.lines[0].amount").value("100000000"));
        post(company, transfer);
        assertThat(balance(company, "4212", "2027-01-31")).isEqualByComparingTo("0");
    }

    // ---- Đảo, quyền

    @Test
    void aReversalNeedsTwoFactorLoginAndPutsTheProfitBack() throws Exception {
        Company company = company();
        book(company, "2026-12-31", "112", "4212", "100000000");
        String transfer = draft(company, 2027);
        reverse(company, transfer).andExpect(status().isConflict());
        post(company, transfer);
        String reversal = idOf(reverse(company, transfer)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.docDate").value("2027-01-01"))
                .andReturn());
        reverse(company, transfer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALREADY-REVERSED"));
        recalculate(company, reversal).andExpect(status().isConflict());
        submit(company, reversal).andExpect(status().isOk());
        String uri = TRANSFERS + "/" + reversal;
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etag(uri, company))
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(company.tenant(), company.approver(), APPROVER))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        approve(company, reversal).andExpect(status().isOk());
        assertThat(entry(company, reversal)).containsExactly("4212|0|100000000", "4211|100000000|0");
        assertThat(balance(company, "4211", "2027-01-31")).isEqualByComparingTo("0");
        post(company, draft(company, 2027));
        assertThat(balance(company, "4211", "2027-01-31")).isEqualByComparingTo("-100000000");
    }

    @Test
    void theMakerCannotApproveAndOtherTenantsSeeNothing() throws Exception {
        Company company = company();
        book(company, "2026-12-31", "112", "4212", "100000000");
        create(company, 2027, "4212")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("targetAccount"));
        String transfer = draft(company, 2027);
        submit(company, transfer).andExpect(status().isOk());
        String uri = TRANSFERS + "/" + transfer;
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etag(uri, company))
                        .with(authentication(TestPrincipals.user(company.tenant(), company.maker(), APPROVER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));
        mvc.perform(delete(uri).header("If-Match", etag(uri, company)).with(company.asMaker()))
                .andExpect(status().isConflict());
        mvc.perform(postJson(TRANSFERS, body(company, 2027, null)).with(company.asApprover()))
                .andExpect(status().isForbidden());
        mvc.perform(get(TRANSFERS + "?year=2027").with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].totalAmount").value("100000000"));
        mvc.perform(get(uri + "/history").with(company.asMaker())).andExpect(status().isOk());

        mvc.perform(get(uri).with(authentication(
                        TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), APPROVER))))
                .andExpect(status().isNotFound());
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.profit_transfer_line set line_no = 9 where profit_transfer_id = '"
                                + transfer + "' returning 1) select count(*) from changed"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "insert into acc.profit_transfer (id, tenant_id) values (gen_random_uuid(), '"
                                + company.tenant() + "')"))
                .isEqualTo("42501");
    }

    // ---- Chạy cùng lúc

    @Test
    void twoDraftsForTheSameYearCreatedTogetherLeaveOne() throws Exception {
        Company company = company();
        book(company, "2026-12-31", "112", "4212", "100000000");
        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> create(company, 2027).andReturn().getResponse().getStatus());
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()))
                .containsExactlyInAnyOrder(201, 422);
    }

    @Test
    void januaryNeverClosesWithoutTheTransferEvenWhenBothHappenTogether() throws Exception {
        Company company = company();
        book(company, "2026-12-31", "112", "4212", "100000000");
        for (int month = 1; month <= 12; month++) {
            period(company, 2026, month, "close", "{}").andExpect(status().isOk());
        }
        String transfer = draft(company, 2027);
        submit(company, transfer).andExpect(status().isOk());
        AtomicInteger next = new AtomicInteger();

        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> (next.getAndIncrement() == 0
                                ? approve(company, transfer)
                                : period(company, 2027, 1, "close", "{}"))
                        .andReturn()
                        .getResponse()
                        .getStatus());

        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        // Duyệt luôn xong; khóa kỳ chỉ xong khi đã thấy chứng từ ghi sổ.
        assertThat(entry(company, transfer)).hasSize(2);
        assertThat(outcomes)
                .filteredOn(outcome -> !Objects.equals(outcome.value(), 200))
                .hasSizeLessThanOrEqualTo(1);
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()))
                .isSubsetOf(200, 409);
    }

    // ---- Thao tác

    private static String body(Company company, int year, String target) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":" + year
                + (target == null ? "" : ",\"targetAccount\":\"" + target + "\"") + "}";
    }

    private ResultActions create(Company company, int year) throws Exception {
        return create(company, year, null);
    }

    private ResultActions create(Company company, int year, String target) throws Exception {
        return mvc.perform(postJson(TRANSFERS, body(company, year, target)).with(company.asMaker()));
    }

    private String draft(Company company, int year) throws Exception {
        return idOf(create(company, year).andExpect(status().isCreated()).andReturn());
    }

    private ResultActions submit(Company company, String transfer) throws Exception {
        return mvc.perform(
                postJson(TRANSFERS + "/" + transfer + "/submit", "{}").with(company.asMaker()));
    }

    private ResultActions recalculate(Company company, String transfer) throws Exception {
        String uri = TRANSFERS + "/" + transfer;
        return mvc.perform(postJson(uri + "/recalculate", "{}")
                .header("If-Match", etag(uri, company))
                .with(company.asMaker()));
    }

    private ResultActions approve(Company company, String transfer) throws Exception {
        String uri = TRANSFERS + "/" + transfer;
        return mvc.perform(postJson(uri + "/approve", "{}")
                .header("If-Match", etag(uri, company))
                .with(company.asApprover()));
    }

    private void post(Company company, String transfer) throws Exception {
        submit(company, transfer).andExpect(status().isOk());
        approve(company, transfer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    private ResultActions reverse(Company company, String transfer) throws Exception {
        return mvc.perform(
                postJson(TRANSFERS + "/" + transfer + "/reverse", "{}").with(company.asMaker()));
    }

    private void closingRun(Company company, int year, int month) throws Exception {
        String runs = "/api/closing-runs";
        String id = idOf(mvc.perform(postJson(
                                runs,
                                "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":" + year + ",\"month\":" + month
                                        + "}")
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        MvcResult submitted = mvc.perform(
                        postJson(runs + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(postJson(runs + "/" + id + "/approve", "{}")
                        .header(
                                "If-Match",
                                Objects.requireNonNull(submitted.getResponse().getHeader("ETag")))
                        .with(company.asApprover()))
                .andExpect(status().isOk());
    }

    private ResultActions period(Company company, int year, int month, String action, String body) throws Exception {
        JsonNode period = json.readTree(
                        mvc.perform(get("/api/fiscal-periods?year=" + year).with(company.asChief()))
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                .get(month - 1);
        return mvc.perform(postJson("/api/fiscal-periods/" + period.get("id").asString() + "/" + action, body)
                .header("If-Match", "\"" + period.get("version").asLong() + "\"")
                .with(company.asChief()));
    }

    private String etag(String uri, Company company) throws Exception {
        return Objects.requireNonNull(mvc.perform(get(uri).with(company.asMaker()))
                .andReturn()
                .getResponse()
                .getHeader("ETag"));
    }

    private String idOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asString();
    }

    // ---- Dữ liệu và so số

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        Company company = new Company(
                tenant,
                TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID()),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID());
        for (int year : new int[] {2026, 2027}) {
            mvc.perform(postJson("/api/fiscal-years", "{\"year\":" + year + "}").with(company.asChief()))
                    .andExpect(status().isCreated());
        }
        return company;
    }

    private void detailAccount(Company company, String code) throws Exception {
        mvc.perform(postJson(
                                "/api/accounts",
                                "{\"code\":\"" + code + "\",\"name\":\"Lợi nhuận " + code
                                        + "\",\"catalogCode\":\"4212\"}")
                        .with(company.asChief()))
                .andExpect(status().isCreated());
    }

    private void book(Company company, String date, String debit, String credit, String amount) {
        BigDecimal value = new BigDecimal(amount);
        inTenant(
                company,
                () -> ledger.post(new LedgerPosting(
                        company.orgUnit(),
                        LocalDate.parse(date),
                        LedgerSource.MANUAL,
                        "TEST_ENTRY",
                        UUID.randomUUID(),
                        null,
                        null,
                        null,
                        "Số mẫu",
                        List.of(
                                new LedgerLine(debit, value, BigDecimal.ZERO, null, null, null, null),
                                new LedgerLine(credit, BigDecimal.ZERO, value, null, null, null, null)))));
    }

    /** Chỉ tiêu 421a, 421b của B01 ngày 31/01/2027. */
    private void assertEquity(Company company, String previousYears, String thisYear) throws Exception {
        JsonNode lines = json.readTree(mvc.perform(get("/api/financial-statements/B01?from=2027-01-01&to=2027-01-31")
                                .with(company.asChief()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("lines");
        List<String> found = new java.util.ArrayList<>();
        lines.forEach(line -> {
            if (line.get("code").asString().startsWith("421")) {
                found.add(
                        line.get("code").asString() + "=" + line.get("current").asString());
            }
        });
        assertThat(found).contains("421a=" + previousYears, "421b=" + thisYear);
    }

    private BigDecimal balance(Company company, String account, String asOf) {
        return inTenant(
                company,
                () -> jdbc.sql("""
                        select coalesce(sum(l.debit - l.credit), 0)
                        from acc.journal_line l join acc.journal_entry e on e.id = l.journal_entry_id
                        where l.account_code = :account and e.entry_date <= :asOf
                        """)
                        .param("account", account)
                        .param("asOf", LocalDate.parse(asOf))
                        .query(BigDecimal.class)
                        .single());
    }

    private List<String> entry(Company company, String document) {
        return inTenant(
                company,
                () -> jdbc.sql("""
                        select l.account_code || '|' || l.debit || '|' || l.credit
                        from acc.journal_line l join acc.journal_entry e on e.id = l.journal_entry_id
                        where e.source_doc_id = :id order by l.line_no
                        """)
                        .param("id", UUID.fromString(document))
                        .query(String.class)
                        .list());
    }

    private <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
