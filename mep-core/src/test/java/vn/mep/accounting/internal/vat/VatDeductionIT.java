package vn.mep.accounting.internal.vat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Khấu trừ thuế GTGT cuối tháng ACC-VAT (ADR 0040, mục 6 của đặc tả) trên PostgreSQL thật. Số liệu tính tay: tháng 5/2026 thuế GTGT đầu
 * ra 12.000.000 (Có 33311), thuế được khấu trừ 8.000.000 (Nợ 1331): khấu trừ 8.000.000, còn phải nộp 4.000.000. Tháng 6 phát sinh thêm
 * thuế được khấu trừ 6.000.000: khấu trừ tiếp 4.000.000 (số đầu ra còn lại), còn được khấu trừ 2.000.000 chuyển sang tháng sau.
 */
@MepWorkerIntegrationTest
class VatDeductionIT {

    private static final String RUNS = "/api/vat-deduction-runs";

    private static final String[] MAKER = {"accounting.vat-deduction:read", "accounting.vat-deduction:create"};
    private static final String[] APPROVER = {"accounting.vat-deduction:read", "accounting.vat-deduction:approve"};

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

    @Autowired
    VatDeductionRunCloseCheck closeCheck;

    private record Company(UUID tenant, UUID orgUnit, UUID maker, UUID approver) {

        RequestPostProcessor asMaker() {
            return authentication(TestPrincipals.user(tenant, maker, MAKER));
        }

        RequestPostProcessor asApprover() {
            return authentication(TestPrincipals.user(tenant, approver, APPROVER));
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-08-01T03:00:00Z"));
    }

    @Test
    void theRunDeductsTheSmallerSideFromTheLedgerBalances() throws Exception {
        Company company = company();
        book(company, "2026-05-10", "112", "33311", "12000000");
        book(company, "2026-05-12", "1331", "112", "8000000");

        String may = postedRun(company, 2026, 5);

        mvc.perform(get(RUNS + "/" + may).with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.docNo").value(org.hamcrest.Matchers.startsWith("KTVAT-2026-")))
                .andExpect(jsonPath("$.docDate").value("2026-05-31"))
                .andExpect(jsonPath("$.totalAmount").value("8000000"))
                .andExpect(jsonPath("$.lines[0].outputAccount").value("33311"))
                .andExpect(jsonPath("$.lines[0].inputAccount").value("1331"));
        List<Map<String, Object>> lines = entryLines(company, UUID.fromString(may), false);
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).containsEntry("account_code", "33311");
        assertThat((BigDecimal) lines.get(0).get("debit")).isEqualByComparingTo("8000000");
        assertThat(lines.get(1)).containsEntry("account_code", "1331");
        assertThat((BigDecimal) lines.get(1).get("credit")).isEqualByComparingTo("8000000");
        assertThat(netOf(company, "1331", "2026-05-31")).isEqualByComparingTo("0");
        assertThat(netOf(company, "33311", "2026-05-31")).isEqualByComparingTo("-4000000");

        // Tháng 6 phát sinh thêm 6.000.000 được khấu trừ: chỉ khấu trừ được số đầu ra còn lại, 4.000.000; 2.000.000
        // chuyển tiếp.
        book(company, "2026-06-15", "1331", "112", "6000000");
        String june = postedRun(company, 2026, 6);
        mvc.perform(get(RUNS + "/" + june).with(company.asMaker()))
                .andExpect(jsonPath("$.totalAmount").value("4000000"));
        assertThat(netOf(company, "1331", "2026-06-30")).isEqualByComparingTo("2000000");
        assertThat(netOf(company, "33311", "2026-06-30")).isEqualByComparingTo("0");
    }

    @Test
    void aMonthWithNothingToDeductOrAlreadyRunIsRefused() throws Exception {
        Company company = company();
        mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-VAT-DEDUCTION-INVALID"));

        book(company, "2026-05-10", "112", "33311", "5000000");
        mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-VAT-DEDUCTION-INVALID"));

        book(company, "2026-05-12", "1331", "112", "3000000");
        postedRun(company, 2026, 5);
        mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-VAT-DEDUCTION-INVALID"));
        mvc.perform(postJson(RUNS, "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":2026,\"month\":13}")
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aRunComputedBeforeNewVatWasBookedIsStaleAndCanBeRecalculated() throws Exception {
        Company company = company();
        book(company, "2026-05-10", "112", "33311", "9000000");
        book(company, "2026-05-12", "1331", "112", "2000000");
        MvcResult created = mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value("2000000"))
                .andReturn();
        String id = idOf(created);

        // Có thêm thuế được khấu trừ 3.000.000 trong tháng sau khi chứng từ đã được tính.
        book(company, "2026-05-20", "1331", "112", "3000000");
        mvc.perform(postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-VAT-DEDUCTION-STALE"));

        mvc.perform(postJson(RUNS + "/" + id + "/recalculate", "{}")
                        .header("If-Match", etag(created))
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value("5000000"));
        approveRun(company, id);
        assertThat(netOf(company, "1331", "2026-05-31")).isEqualByComparingTo("0");
    }

    @Test
    void monthsMustBeRunInOrderAndReversedInReverseOrder() throws Exception {
        Company company = company();
        book(company, "2026-05-10", "112", "33311", "10000000");
        book(company, "2026-05-12", "1331", "112", "4000000");
        book(company, "2026-06-10", "1331", "112", "3000000");
        String may = postedRun(company, 2026, 5);
        String june = postedRun(company, 2026, 6);

        // Tháng 5 đã có chứng từ nên không lập lại cho tháng 4 hay đảo tháng 5 khi tháng 6 còn hiệu lực.
        mvc.perform(postJson(RUNS, run(company, 2026, 4)).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-VAT-DEDUCTION-INVALID"));
        mvc.perform(postJson(RUNS + "/" + may + "/reverse", "{\"docDate\":\"2026-05-31\"}")
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-VAT-DEDUCTION-INVALID"));

        String juneReversal = reverse(company, june, "2026-06-30");
        mvc.perform(postJson(RUNS + "/" + june + "/reverse", "{}").with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALREADY-REVERSED"));
        // Phiếu đảo tháng 6 còn nháp: chứng từ tháng 6 vẫn còn hiệu lực, tháng 5 chưa đảo được.
        mvc.perform(postJson(RUNS + "/" + may + "/reverse", "{\"docDate\":\"2026-05-31\"}")
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity());
        // Phiếu đảo phải ghi đúng ngày chứng từ gốc, không ngày khác.
        mvc.perform(postJson(RUNS + "/" + may + "/reverse", "{\"docDate\":\"2026-07-04\"}")
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-VAT-DEDUCTION-INVALID"));
        // Phiếu đảo tháng 5 chưa trình được trong lúc tháng 6 còn hiệu lực: kiểm cả ở bước trình.
        approveReversal(company, juneReversal);
        assertThat(netOf(company, "1331", "2026-06-30")).isEqualByComparingTo("3000000");

        // Tháng 6 đã đảo thì tháng 5 đảo được, và lập lại tháng 6 được.
        String mayReversal = reverse(company, may, "2026-05-31");
        approveReversal(company, mayReversal);
        assertThat(netOf(company, "1331", "2026-06-30")).isEqualByComparingTo("7000000");
        List<Map<String, Object>> reversed = entryLines(company, UUID.fromString(mayReversal), true);
        assertThat(reversed).hasSize(2);
        assertThat(reversed.get(0)).containsEntry("account_code", "33311");
        assertThat((BigDecimal) reversed.get(0).get("credit")).isEqualByComparingTo("4000000");
        assertThat(reversed.get(1)).containsEntry("account_code", "1331");
        assertThat((BigDecimal) reversed.get(1).get("debit")).isEqualByComparingTo("4000000");
        // Lập lại tháng 5: sổ cái đến hết tháng 5 chỉ có một lần khấu trừ (đầu vào 4.000.000 hết, đầu ra còn
        // 6.000.000).
        postedRun(company, 2026, 5);
        assertThat(netOf(company, "1331", "2026-05-31")).isEqualByComparingTo("0");
        assertThat(netOf(company, "33311", "2026-05-31")).isEqualByComparingTo("-6000000");
    }

    @Test
    void aReversalCannotBeSubmittedWhileALaterMonthIsStillEffective() throws Exception {
        Company company = company();
        book(company, "2026-05-10", "112", "33311", "10000000");
        book(company, "2026-05-12", "1331", "112", "4000000");
        book(company, "2026-06-10", "1331", "112", "3000000");
        String may = postedRun(company, 2026, 5);
        String mayReversal = reverse(company, may, "2026-05-31");
        postedRun(company, 2026, 6);

        mvc.perform(postJson(RUNS + "/" + mayReversal + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-VAT-DEDUCTION-INVALID"));
    }

    @Test
    void aRunBecomesStaleAtApprovalWhenNewVatIsBookedAfterSubmitting() throws Exception {
        Company company = company();
        book(company, "2026-05-10", "112", "33311", "9000000");
        book(company, "2026-05-12", "1331", "112", "2000000");
        String id = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();

        book(company, "2026-05-20", "1331", "112", "3000000");
        mvc.perform(postJson(RUNS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-VAT-DEDUCTION-STALE"));
        assertThat(netOf(company, "1331", "2026-05-31")).isEqualByComparingTo("5000000");
    }

    @Test
    void approvingAReversalNeedsTwoFactorLoginButAnOrdinaryRunDoesNot() throws Exception {
        Company company = company();
        book(company, "2026-05-10", "112", "33311", "5000000");
        book(company, "2026-05-12", "1331", "112", "5000000");
        String may = postedRun(company, 2026, 5);
        String reversal = reverse(company, may, "2026-05-31");
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + reversal + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();

        mvc.perform(postJson(RUNS + "/" + reversal + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(company.tenant(), company.approver, APPROVER))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        mvc.perform(postJson(RUNS + "/" + reversal + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    @Test
    void theMakerCannotApproveAndTheRightPermissionsAreNeeded() throws Exception {
        Company company = company();
        book(company, "2026-05-10", "112", "33311", "5000000");
        book(company, "2026-05-12", "1331", "112", "5000000");
        String id = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();

        mvc.perform(postJson(RUNS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), company.maker, "accounting.vat-deduction:approve"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));
        mvc.perform(postJson(RUNS, run(company, 2026, 6))
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.vat-deduction:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS + "/" + id)
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.allocation:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS)
                        .param("from", "2026-01-01")
                        .param("to", "2026-12-31")
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id));
        mvc.perform(get(RUNS + "/" + id + "/history").with(company.asMaker())).andExpect(status().isOk());
    }

    @Test
    void anotherTenantCanNeitherReadNorWriteTheRuns() throws Exception {
        Company company = company();
        book(company, "2026-05-10", "112", "33311", "5000000");
        book(company, "2026-05-12", "1331", "112", "5000000");
        String id = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        String[] other = {"accounting.vat-deduction:read", "accounting.vat-deduction:approve"};

        mvc.perform(get(RUNS + "/" + id)
                        .with(authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), other))))
                .andExpect(status().isNotFound());
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.vat_deduction_run_line set amount = 1 where vat_deduction_run_id = '"
                                + id + "' returning 1) select count(*) from changed"))
                .isZero();
        mvc.perform(postJson(RUNS + "/" + id + "/return", "{\"comment\":\"Thử từ tenant khác\"}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), other))))
                .andExpect(status().isNotFound());
    }

    @Test
    void anUnpostedRunBlocksClosingThePeriodItIsDatedIn() throws Exception {
        Company company = company();
        book(company, "2026-05-10", "112", "33311", "5000000");
        book(company, "2026-05-12", "1331", "112", "5000000");
        String id = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        LocalDate from = LocalDate.of(2026, 5, 1);
        LocalDate to = LocalDate.of(2026, 5, 31);
        assertThat(inTenant(company, () -> closeCheck.pendingWork(from, to))).isPresent();
        approveRun(company, id);
        assertThat(inTenant(company, () -> closeCheck.pendingWork(from, to))).isEmpty();
    }

    @Test
    void aDraftRunCanBeDeletedAndTheMonthRunAgain() throws Exception {
        Company company = company();
        book(company, "2026-05-10", "112", "33311", "5000000");
        book(company, "2026-05-12", "1331", "112", "5000000");
        MvcResult created = mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn();
        mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(delete(RUNS + "/" + idOf(created))
                        .header("If-Match", etag(created))
                        .with(company.asMaker()))
                .andExpect(status().isNoContent());
        postedRun(company, 2026, 5);
    }

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2026}")
                        .with(authentication(
                                TestPrincipals.user(tenant, UUID.randomUUID(), "accounting.period:create"))))
                .andExpect(status().isCreated());
        return new Company(tenant, orgUnit, UUID.randomUUID(), UUID.randomUUID());
    }

    /** Ghi một bút toán {@code Nợ debit / Có credit} số {@code amount} vào sổ cái (nguồn ghi tay của test). */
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
                        "Thử khấu trừ thuế GTGT",
                        List.of(
                                new LedgerLine(debit, value, BigDecimal.ZERO, null, null, null, null),
                                new LedgerLine(credit, BigDecimal.ZERO, value, null, null, null, null)))));
    }

    private static String run(Company company, int year, int month) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":" + year + ",\"month\":" + month + "}";
    }

    private String postedRun(Company company, int year, int month) throws Exception {
        String id = idOf(mvc.perform(postJson(RUNS, run(company, year, month)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        approveRun(company, id);
        return id;
    }

    private void approveRun(Company company, String id) throws Exception {
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(postJson(RUNS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    private String reverse(Company company, String id, String date) throws Exception {
        return idOf(mvc.perform(postJson(RUNS + "/" + id + "/reverse", "{\"docDate\":\"" + date + "\"}")
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private void approveReversal(Company company, String id) throws Exception {
        approveRun(company, id);
    }

    private static String etag(MvcResult result) {
        return Objects.requireNonNull(result.getResponse().getHeader("ETag"));
    }

    private String idOf(MvcResult result) throws Exception {
        JsonNode node = json.readTree(result.getResponse().getContentAsString());
        return node.get("id").asString();
    }

    private List<Map<String, Object>> entryLines(Company company, UUID doc, boolean reversal) {
        return inTenant(
                company,
                () -> jdbc.sql("""
                                select jl.account_code, jl.debit, jl.credit
                                from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                                where je.source_doc_type = 'VAT_DEDUCTION_RUN' and je.source_doc_id = :d
                                  and (je.reversal_of_id is not null) = :r
                                order by jl.line_no
                                """).param("d", doc).param("r", reversal).query().listOfRows());
    }

    /** Số dư (Nợ trừ Có) của tài khoản đến hết ngày {@code asOf}. */
    private BigDecimal netOf(Company company, String account, String asOf) {
        return inTenant(
                company,
                () -> jdbc.sql("""
                                select coalesce(sum(jl.debit) - sum(jl.credit), 0)
                                from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                                where jl.account_code = :a and je.entry_date <= :d
                                """)
                        .param("a", account)
                        .param("d", LocalDate.parse(asOf))
                        .query(BigDecimal.class)
                        .single());
    }

    private <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
