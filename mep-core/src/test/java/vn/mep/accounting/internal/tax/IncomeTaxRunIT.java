package vn.mep.accounting.internal.tax;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Chứng từ thuế thu nhập doanh nghiệp (ADR 0071) trên PostgreSQL thật. Tình huống 35, 37 và 38 so từng số với
 * {@code docs/phases/bo-sung/data/README.md}: đỏ thì xem lại phép tính của chương trình, không sửa số. Tình huống 34 ở {@code IncomeTaxYearIT}.
 */
@MepWorkerIntegrationTest
class IncomeTaxRunIT {

    private static final String RUNS = "/api/income-tax-runs";
    private static final String INVALID = "MEP-ACC-INCOME-TAX-INVALID";
    private static final String STALE = "MEP-ACC-INCOME-TAX-STALE";
    private static final String RATE_20 = "\"taxRate\":\"20\",\"rateReason\":\"Kế toán xác nhận thuế suất\"";

    private static final String[] MAKER = {
        "accounting.income-tax:read",
        "accounting.income-tax:create",
        "accounting.profit-transfer:read",
        "accounting.profit-transfer:create",
        "accounting.closing:read",
        "accounting.closing:create"
    };
    private static final String[] APPROVER = {
        "accounting.income-tax:read",
        "accounting.income-tax:approve",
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
    DocumentIntegrityJob integrityJob;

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
    void theRateIsSuggestedOnlyFromAFullPreviousYear() throws Exception {
        Company company = company();
        book(company, "2026-01-15", "112", "511", "2600000000");
        book(company, "2026-05-15", "112", "515", "50000000");
        book(company, "2026-06-15", "112", "711", "400000000");
        book(company, "2026-07-15", "521", "112", "100000000");
        profit(company, "2027-03-10", "100000000");
        String run = idOf(
                create(company, 2027, 1, "").andExpect(status().isCreated()).andReturn());
        found(company, run)
                .andExpect(jsonPath("$.docDate").value("2027-03-31"))
                .andExpect(jsonPath("$.previousRevenue").value("3050000000"))
                .andExpect(jsonPath("$.suggestedRate").value("17"))
                .andExpect(jsonPath("$.taxRate").value("17"))
                .andExpect(jsonPath("$.cumulativeTax").value("17000000"));
        update(company, run, "\"taxRate\":\"15\"")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(INVALID))
                .andExpect(jsonPath("$.errors[0].field").value("rateReason"))
                .andExpect(jsonPath("$.errors[0].message").value(containsString("17%")));
        update(company, run, "\"taxRate\":\"15\",\"rateReason\":\"Cơ quan thuế xác nhận mức 15%\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cumulativeTax").value("15000000"));
        update(
                        company,
                        run,
                        "\"taxRate\":\"17\",\"reductionPercent\":\"12.5\",\"reductionReason\":\"Nghị quyết giảm thuế\",\"items\":["
                                + item("INCREASE", "Chi phí không được trừ", "3000000.00") + "]")
                .andExpect(status().isOk());
        post(company, run);
        integrityJob.run();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        company.tenant(),
                        "select count(*) from plt.document_integrity_issue where document_id = '" + run + "'"))
                .isZero();

        Company partial = company();
        book(partial, "2026-04-15", "112", "511", "2600000000");
        create(partial, 2027, 1, "")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("taxRate"));
        create(partial, 2027, 1, "\"taxRate\":\"17\"")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("rateReason"));
        create(partial, 2027, 1, "\"taxRate\":\"17\",\"rateReason\":\"Quy đổi ra 12 tháng là 3,47 tỷ\"")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.suggestedRate").doesNotExist());
    }

    @Test
    void lossesMoveForFiveYearsAndNeverBeyondTheIncome() throws Exception {
        Company company = company();
        profit(company, "2026-06-10", "100000000");
        create(company, 0, RATE_20 + "," + losses("2024:150000000"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(INVALID))
                .andExpect(jsonPath("$.errors[0].message").value(containsString("tối đa 100000000")));
        create(company, 0, RATE_20 + "," + losses("2020:10000000"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].message").value(containsString("tới hết năm 2025")));
        // Hai lỗi cùng lúc thì báo cả hai.
        create(company, 0, RATE_20 + "," + losses("2020:10000000", "2024:150000000"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors.length()").value(2));
        create(company, 0, RATE_20 + "," + losses("2021:40000000", "2024:60000000"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.taxableIncome").value("0"))
                .andExpect(jsonPath("$.amount").value("0"))
                .andExpect(jsonPath("$.warnings.length()").value(2));
    }

    @Test
    void theSystemRemembersALossAndWarnsWhenMoreIsUsed() throws Exception {
        Company company = company();
        openYear(company, 2028);
        profit(company, "2026-06-10", "-90000000");
        String loss = posted(company, 0, RATE_20);
        assertThat(entry(company, loss)).isEmpty();
        profit(company, "2027-06-10", "50000000");
        posted(company, 2027, 0, RATE_20 + "," + losses("2026:50000000"));
        mvc.perform(get(RUNS + "/summary?year=2027").with(company.asMaker()))
                .andExpect(jsonPath("$.losses.length()").value(1))
                .andExpect(jsonPath("$.losses[0].year").value(2026))
                .andExpect(jsonPath("$.losses[0].loss").value("90000000"))
                .andExpect(jsonPath("$.losses[0].used").value("50000000"))
                .andExpect(jsonPath("$.losses[0].remaining").value("40000000"))
                .andExpect(jsonPath("$.losses[0].lastYear").value(2031));
        profit(company, "2028-06-10", "60000000");
        create(company, 2028, 0, RATE_20 + "," + losses("2026:60000000"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.taxableIncome").value("0"))
                .andExpect(jsonPath("$.warnings.length()").value(1))
                .andExpect(jsonPath("$.warnings[0]").value(containsString("20000000 đồng")));
    }

    @Test
    void aCorrectionOfTheOldYearFlowsThroughTaxClosingAndTheTransfer() throws Exception {
        Company company = company();
        profit(company, "2026-12-20", "800000000");
        posted(company, 0, RATE_20 + ",\"items\":[" + item("DECREASE", "Thu nhập đã tính thuế", "100000000") + "]");
        closingRun(company, 2026, 12);
        for (int month = 1; month <= 12; month++) {
            period(company, 2026, month, "close", "{}").andExpect(status().isOk());
        }
        transfer(company);
        assertThat(balance(company, "4211", "2027-01-01")).isEqualByComparingTo("-660000000");
        profit(company, "2027-01-15", "5000000");
        closingRun(company, 2027, 1);
        period(company, 2027, 1, "close", "{}").andExpect(status().isOk());

        String reason = "{\"reason\":\"Bổ sung chi phí năm trước\"}";
        period(company, 2027, 1, "reopen", reason).andExpect(status().isOk());
        period(company, 2026, 12, "reopen", reason).andExpect(status().isOk());
        book(company, "2026-12-31", "6428", "112", "10000000");
        String extra = draft(company, 0, "");
        found(company, extra)
                .andExpect(jsonPath("$.ledgerProfit").value("790000000"))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.bookedTax").value("140000000"))
                .andExpect(jsonPath("$.cumulativeTax").value("138000000"))
                .andExpect(jsonPath("$.amount").value("-2000000"));
        post(company, extra);
        assertThat(entry(company, extra)).containsExactly("3334|2000000|0", "82111|0|2000000");
        closingRun(company, 2026, 12);
        assertThat(balance(company, "4212", "2026-12-31")).isEqualByComparingTo("-652000000");
        assertThat(balance(company, "4212", "2027-01-01")).isEqualByComparingTo("8000000");
        transfer(company);
        assertThat(balance(company, "4211", "2027-01-01")).isEqualByComparingTo("-652000000");
        assertThat(balance(company, "4212", "2027-01-01")).isEqualByComparingTo("0");
        assertEquity(company, "652000000", "5000000");
    }

    // ---- Lấy số từ sổ

    @Test
    void theProfitIsLineFiftyOfTheIncomeStatementAndClosingDoesNotChangeIt() throws Exception {
        Company company = company();
        profit(company, "2026-01-10", "500000000");
        book(company, "2026-01-11", "521", "112", "10000000");
        book(company, "2026-01-12", "632", "112", "200000000");
        book(company, "2026-01-13", "112", "515", "3000000");
        book(company, "2026-01-14", "635", "112", "7000000");
        book(company, "2026-01-15", "6418", "112", "20000000");
        book(company, "2026-01-16", "112", "711", "9000000");
        book(company, "2026-01-17", "811", "112", "4000000");
        closingRun(company, 2026, 1);
        book(company, "2026-03-17", "6428", "112", "1000000");
        JsonNode b02 = incomeStatement(company);
        String profit = line(b02, "50");
        assertThat(profit).isEqualTo("270000000");
        assertThat(warningCodes(b02)).contains("INCOME_TAX_MISSING");
        String run = draft(company, 1, RATE_20);
        found(company, run).andExpect(jsonPath("$.ledgerProfit").value(profit));
        post(company, run);
        JsonNode after = incomeStatement(company);
        assertThat(line(after, "51")).isEqualTo("54000000");
        assertThat(warningCodes(after)).doesNotContain("INCOME_TAX_MISSING");
    }

    @Test
    void taxBookedByHandShowsUpAndCountsOnlyWhenTheAccountantSaysSo() throws Exception {
        Company company = company();
        profit(company, "2026-02-10", "100000000");
        book(company, "2026-03-31", "82111", "3334", "12000000");
        String run = draft(company, 1, RATE_20);
        found(company, run)
                .andExpect(jsonPath("$.outsideExpense").value("12000000"))
                .andExpect(jsonPath("$.amount").value("20000000"))
                .andExpect(jsonPath("$.warnings[0]").value(containsString("12000000 đồng ngoài chứng từ thuế")));
        update(company, run, RATE_20 + ",\"bookedOutside\":\"12000000\"")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("bookedOutsideReason"));
        update(
                        company,
                        run,
                        RATE_20 + ",\"bookedOutside\":\"12000000\",\"bookedOutsideReason\":\"Phiếu kế toán tạm tính\"")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value("8000000"))
                .andExpect(jsonPath("$.warnings.length()").value(0));
        update(company, run, RATE_20 + ",\"priorProfit\":\"5000000\",\"reductionPercent\":\"30\"")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[*].field")
                        .value(org.hamcrest.Matchers.containsInAnyOrder(
                                "reductionReason", "priorProfitReason", "priorProfit")));
        update(company, run, RATE_20 + ",\"reductionPercent\":\"30\",\"reductionReason\":\"Nghị định 398/2026\"")
                .andExpect(jsonPath("$.amount").value("14000000"));
        create(company, 1, "\"taxRate\":\"20.123\",\"items\":[" + item("INCREASE", "", "0") + "]")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(3));
    }

    // ---- Trình tự

    @Test
    void theLedgerIsReadAgainAtSubmitAndAtEveryApproval() throws Exception {
        Company company = company();
        profit(company, "2026-02-10", "100000000");
        String run = draft(company, 1, RATE_20);
        create(company, 1, RATE_20)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(INVALID));
        profit(company, "2026-03-10", "1000000");
        submit(company, run)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(STALE))
                .andExpect(jsonPath("$.errors[0].field").value("ledgerProfit"));
        recalculate(company, run).andExpect(jsonPath("$.amount").value("20200000"));
        submit(company, run).andExpect(status().isOk());
        period(company, 2026, 1, "close", "{}").andExpect(status().isOk());
        profit(company, "2026-03-11", "2000000");
        approve(company, run)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(STALE));
        assertThat(entry(company, run)).isEmpty();
        String uri = RUNS + "/" + run;
        mvc.perform(postJson(uri + "/return", "{\"comment\":\"Tính lại\"}")
                        .header("If-Match", etag(uri, company))
                        .with(authentication(TestPrincipals.user(company.tenant(), UUID.randomUUID(), APPROVER))))
                .andExpect(status().isOk());
        recalculate(company, run).andExpect(jsonPath("$.amount").value("20600000"));
        post(company, run);
    }

    @Test
    void anUnpostedRunBlocksClosingItsPeriodOnly() throws Exception {
        Company company = company();
        book(company, "2026-02-10", "112", "3388", "100000000");
        String run = draft(company, 1, RATE_20);
        period(company, 2026, 1, "close", "{}").andExpect(status().isOk());
        period(company, 2026, 2, "close", "{}").andExpect(status().isOk());
        period(company, 2026, 3, "close", "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("1 chứng từ thuế thu nhập doanh nghiệp")));
        post(company, run);
        period(company, 2026, 3, "close", "{}").andExpect(status().isOk());
    }

    @Test
    void laterPeriodsBlockEarlierOnesAndReversalsGoBackwards() throws Exception {
        Company company = company();
        profit(company, "2026-02-10", "100000000");
        String first = posted(company, 1, RATE_20);
        profit(company, "2026-05-10", "50000000");
        String second = posted(company, 2, "");
        create(company, 1, "")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(containsString("quý 2/2026")));
        reverse(company, first)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-NOT-REVERSIBLE"));
        String reversal = idOf(reverse(company, second)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.docDate").value("2026-06-30"))
                .andReturn());
        update(company, reversal, RATE_20).andExpect(status().isConflict());
        submit(company, reversal).andExpect(status().isOk());
        String uri = RUNS + "/" + reversal;
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etag(uri, company))
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(company.tenant(), company.approver(), APPROVER))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        approve(company, reversal).andExpect(status().isOk());
        assertThat(entry(company, reversal)).containsExactly("82111|0|10000000", "3334|10000000|0");
        String annual = draft(company, 0, "");
        found(company, annual)
                .andExpect(jsonPath("$.bookedTax").value("20000000"))
                .andExpect(jsonPath("$.amount").value("10000000"));
        post(company, annual);
        create(company, 4, "").andExpect(status().isUnprocessableContent());
        post(
                company,
                idOf(reverse(company, annual).andExpect(status().isCreated()).andReturn()));
        post(
                company,
                idOf(reverse(company, first).andExpect(status().isCreated()).andReturn()));
        assertThat(balance(company, "3334", "2026-12-31")).isEqualByComparingTo("0");
    }

    @Test
    void copiedLossesShrinkToTheIncomeOfTheNewPeriod() throws Exception {
        Company company = company();
        profit(company, "2026-02-10", "100000000");
        posted(company, 1, RATE_20 + "," + losses("2023:30000000", "2024:20000000"));
        profit(company, "2026-05-10", "-60000000");
        create(company, 2, "")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].amount").value("30000000"))
                .andExpect(jsonPath("$.items[1].amount").value("10000000"))
                .andExpect(jsonPath("$.taxableIncome").value("0"));
    }

    // ---- Quyền, chạy cùng lúc

    @Test
    void theMakerCannotApproveAndOtherTenantsSeeNothing() throws Exception {
        Company company = company();
        profit(company, "2026-02-10", "100000000");
        String run = draft(company, 1, RATE_20);
        submit(company, run).andExpect(status().isOk());
        String uri = RUNS + "/" + run;
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etag(uri, company))
                        .with(authentication(TestPrincipals.user(company.tenant(), company.maker(), APPROVER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));
        mvc.perform(delete(uri).header("If-Match", etag(uri, company)).with(company.asMaker()))
                .andExpect(status().isConflict());
        mvc.perform(postJson(RUNS, body(company, 2026, 1, RATE_20)).with(company.asApprover()))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS + "/summary?year=2026").with(company.asChief())).andExpect(status().isForbidden());
        mvc.perform(get(RUNS + "?year=2026&status=PENDING_APPROVAL").with(company.asMaker()))
                .andExpect(jsonPath("$.items[0].amount").value("20000000"));
        mvc.perform(get(uri + "/history").with(company.asMaker())).andExpect(status().isOk());

        RequestPostProcessor stranger =
                authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), APPROVER));
        mvc.perform(get(uri).with(stranger)).andExpect(status().isNotFound());
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "select count(*) from acc.income_tax_run where id = '" + run + "'"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "insert into acc.income_tax_run_item (id, tenant_id) values (gen_random_uuid(), '"
                                + company.tenant() + "')"))
                .isEqualTo("42501");
    }

    @Test
    void twoRunsForTheSameYearCreatedTogetherLeaveOne() throws Exception {
        Company company = company();
        profit(company, "2026-02-10", "100000000");
        AtomicInteger next = new AtomicInteger();
        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> create(company, next.incrementAndGet(), RATE_20)
                        .andReturn()
                        .getResponse()
                        .getStatus());
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()))
                .containsExactlyInAnyOrder(201, 422);
    }

    // ---- Thao tác

    private static String item(String kind, String description, String amount) {
        return "{\"kind\":\"" + kind + "\",\"description\":\"" + description + "\",\"amount\":\"" + amount + "\"}";
    }

    /** {@code "2024:150000000"} là lỗ năm 2024. */
    private static String losses(String... entries) {
        List<String> items = new java.util.ArrayList<>();
        for (String entry : entries) {
            String[] parts = entry.split(":");
            items.add("{\"kind\":\"LOSS\",\"lossYear\":" + parts[0] + ",\"amount\":\"" + parts[1] + "\"}");
        }
        return "\"items\":[" + String.join(",", items) + "]";
    }

    /** {@code quarter} 0 là chứng từ năm. */
    private static String body(Company company, int year, int quarter, String content) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":" + year
                + (quarter == 0 ? "" : ",\"quarter\":" + quarter)
                + (content.isEmpty() ? "" : ",\"content\":{" + content + "}") + "}";
    }

    private ResultActions create(Company company, int quarter, String content) throws Exception {
        return create(company, 2026, quarter, content);
    }

    private ResultActions create(Company company, int year, int quarter, String content) throws Exception {
        return mvc.perform(postJson(RUNS, body(company, year, quarter, content)).with(company.asMaker()));
    }

    private String draft(Company company, int quarter, String content) throws Exception {
        return idOf(create(company, quarter, content)
                .andExpect(status().isCreated())
                .andReturn());
    }

    private String posted(Company company, int quarter, String content) throws Exception {
        return posted(company, 2026, quarter, content);
    }

    private String posted(Company company, int year, int quarter, String content) throws Exception {
        String run = idOf(create(company, year, quarter, content)
                .andExpect(status().isCreated())
                .andReturn());
        post(company, run);
        return run;
    }

    private ResultActions found(Company company, String run) throws Exception {
        return mvc.perform(get(RUNS + "/" + run).with(company.asMaker())).andExpect(status().isOk());
    }

    private ResultActions update(Company company, String run, String content) throws Exception {
        String uri = RUNS + "/" + run;
        return mvc.perform(put(uri).header("If-Match", etag(uri, company))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{" + content + "}")
                .with(company.asMaker()));
    }

    /** Lãi {@code amount}, số âm là lỗ. */
    private void profit(Company company, String date, String amount) {
        if (amount.startsWith("-")) {
            book(company, date, "6428", "112", amount.substring(1));
        } else {
            book(company, date, "112", "511", amount);
        }
    }

    private void transfer(Company company) throws Exception {
        String transfers = "/api/profit-transfers";
        String id = idOf(mvc.perform(postJson(transfers, "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":2027}")
                        .with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        String uri = transfers + "/" + id;
        mvc.perform(postJson(uri + "/submit", "{}").with(company.asMaker())).andExpect(status().isOk());
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", etag(uri, company))
                        .with(company.asApprover()))
                .andExpect(status().isOk());
    }

    private JsonNode incomeStatement(Company company) throws Exception {
        return json.readTree(mvc.perform(get("/api/financial-statements/B02?from=2026-01-01&to=2026-03-31")
                        .with(company.asChief()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    private static String line(JsonNode statement, String code) {
        for (JsonNode line : statement.get("lines")) {
            if (line.get("code").asString().equals(code)) {
                return line.get("current").asString();
            }
        }
        throw new AssertionError("Không có chỉ tiêu " + code);
    }

    private static List<String> warningCodes(JsonNode statement) {
        List<String> codes = new java.util.ArrayList<>();
        statement
                .get("warnings")
                .forEach(warning -> codes.add(warning.get("code").asString()));
        return codes;
    }

    private ResultActions submit(Company company, String run) throws Exception {
        return mvc.perform(postJson(RUNS + "/" + run + "/submit", "{}").with(company.asMaker()));
    }

    private ResultActions recalculate(Company company, String run) throws Exception {
        String uri = RUNS + "/" + run;
        return mvc.perform(postJson(uri + "/recalculate", "{}")
                .header("If-Match", etag(uri, company))
                .with(company.asMaker()));
    }

    private ResultActions approve(Company company, String run) throws Exception {
        String uri = RUNS + "/" + run;
        return mvc.perform(postJson(uri + "/approve", "{}")
                .header("If-Match", etag(uri, company))
                .with(company.asApprover()));
    }

    private void post(Company company, String run) throws Exception {
        submit(company, run).andExpect(status().isOk());
        approve(company, run)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    private ResultActions reverse(Company company, String run) throws Exception {
        return mvc.perform(postJson(RUNS + "/" + run + "/reverse", "{}").with(company.asMaker()));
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
            openYear(company, year);
        }
        return company;
    }

    private void openYear(Company company, int year) throws Exception {
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":" + year + "}").with(company.asChief()))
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
