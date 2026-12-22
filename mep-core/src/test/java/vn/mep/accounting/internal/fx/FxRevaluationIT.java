package vn.mep.accounting.internal.fx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import vn.mep.accounting.internal.gl.ForeignAmount;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Đánh giá lại số dư ngoại tệ cuối tháng ACC-FX (ADR 0041 bước 4c, mục 6 của đặc tả) trên PostgreSQL thật. Bộ số liệu tính tay (ý kiến
 * chuyên môn kế toán, 2026-12-22):
 * <ul>
 *   <li>10/01/2027 Nợ 112 USD 10.000 × 25.000 = 250.000.000 / Có 41111; 15/01 Nợ 112 EUR 2.000,50 × 27.000,1234 = 54.013.747 / Có
 *       41111; 20/01 Nợ 6428 / Có 3411 USD 4.000 × 25.100 = 100.400.000.</li>
 *   <li>Tỷ giá 31/01: USD mua 25.300, bán 25.450; EUR mua 26.800,5, bán 27.200. Chênh lệch: 112 USD +3.000.000, 112 EUR −399.347, 3411
 *       USD −1.400.000; 413 ròng Có 1.200.653 → Nợ 413 / Có 515 1.200.653.</li>
 *   <li>Tỷ giá 28/02: USD mua 25.200, bán 25.350; EUR không có dòng mới. Chênh lệch: 112 USD −1.000.000, 112 EUR 0, 3411 USD +400.000;
 *       413 ròng Nợ 600.000 → Nợ 635 / Có 413 600.000.</li>
 * </ul>
 */
@MepWorkerIntegrationTest
class FxRevaluationIT {

    private static final String RUNS = "/api/fx-revaluation-runs";

    private static final String[] MAKER = {"accounting.fx-revaluation:read", "accounting.fx-revaluation:create"};
    private static final String[] APPROVER = {"accounting.fx-revaluation:read", "accounting.fx-revaluation:approve"};
    private static final String[] MASTER = {
        "masterdata.currency:create", "masterdata.currency:read", "masterdata.exchange-rate:create"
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

    @Autowired
    FxRevaluationRunCloseCheck closeCheck;

    private record Company(UUID tenant, UUID orgUnit, UUID maker, UUID approver, Map<String, String> currencies) {

        RequestPostProcessor asMaker() {
            return authentication(TestPrincipals.user(tenant, maker, MAKER));
        }

        RequestPostProcessor asApprover() {
            return authentication(TestPrincipals.user(tenant, approver, APPROVER));
        }

        RequestPostProcessor asMaster() {
            return authentication(TestPrincipals.user(tenant, approver, MASTER));
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2027-03-05T03:00:00Z"));
    }

    @Test
    void monthEndRevaluationPostsDifferencesThroughTheExchangeDifferenceAccountAndClosesTheNet() throws Exception {
        Company company = company();
        bookSample(company);
        rate(company, "USD", "2027-01-31", "25300", "25450");
        rate(company, "EUR", "2027-01-31", "26800.5", "27200");

        String january = postedRun(company, 2027, 1);

        mvc.perform(get(RUNS + "/" + january).with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.docNo").value(org.hamcrest.Matchers.startsWith("DGNT-2027-")))
                .andExpect(jsonPath("$.docDate").value("2027-01-31"))
                .andExpect(jsonPath("$.differenceAccount").value("413"))
                .andExpect(jsonPath("$.totalGain").value("3000000"))
                .andExpect(jsonPath("$.totalLoss").value("1799347"))
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.lines[0].accountCode").value("112"))
                .andExpect(jsonPath("$.lines[0].currency").value("EUR"))
                .andExpect(jsonPath("$.lines[0].fxBalance").value("2000.500"))
                .andExpect(jsonPath("$.lines[0].bookAmount").value("54013747"))
                .andExpect(jsonPath("$.lines[0].appliedRate").value("26800.5000"))
                .andExpect(jsonPath("$.lines[0].revaluedAmount").value("53614400"))
                .andExpect(jsonPath("$.lines[0].difference").value("-399347"))
                .andExpect(jsonPath("$.lines[1].currency").value("USD"))
                .andExpect(jsonPath("$.lines[1].difference").value("3000000"))
                .andExpect(jsonPath("$.lines[2].accountCode").value("3411"))
                .andExpect(jsonPath("$.lines[2].appliedRate").value("25450.0000"))
                .andExpect(jsonPath("$.lines[2].difference").value("-1400000"));
        List<Map<String, Object>> lines = entryLines(company, UUID.fromString(january), false);
        // Theo dòng chứng từ: 112 EUR (lỗ), 112 USD (lãi), 3411 USD (lỗ), rồi kết chuyển số ròng của 413.
        assertThat(lines).hasSize(8);
        assertLine(lines.get(0), "413", "399347", "0", null);
        assertLine(lines.get(1), "112", "0", "399347", "EUR");
        assertLine(lines.get(2), "112", "3000000", "0", "USD");
        assertLine(lines.get(3), "413", "0", "3000000", null);
        assertLine(lines.get(4), "413", "1400000", "0", null);
        assertLine(lines.get(5), "3411", "0", "1400000", "USD");
        assertLine(lines.get(6), "413", "1200653", "0", null);
        assertLine(lines.get(7), "515", "0", "1200653", null);
        assertThat((BigDecimal) lines.get(2).get("fx_amount")).isEqualByComparingTo("0");
        assertThat((BigDecimal) lines.get(2).get("fx_rate")).isEqualByComparingTo("25300");
        assertThat(netOf(company, "413", null, "2027-01-31")).isEqualByComparingTo("0");
        assertThat(netOf(company, "515", null, "2027-01-31")).isEqualByComparingTo("-1200653");
        assertThat(netOf(company, "112", "USD", "2027-01-31")).isEqualByComparingTo("253000000");
        assertThat(netOf(company, "112", "EUR", "2027-01-31")).isEqualByComparingTo("53614400");
        assertThat(netOf(company, "3411", "USD", "2027-01-31")).isEqualByComparingTo("-101800000");

        // Tháng 2 không phát sinh, chỉ đổi tỷ giá USD. EUR dùng lại dòng 31/01 nên chênh lệch 0:
        // vẫn có dòng trên chứng từ, không có dòng bút toán.
        rate(company, "USD", "2027-02-28", "25200", "25350");
        String february = postedRun(company, 2027, 2);
        mvc.perform(get(RUNS + "/" + february).with(company.asMaker()))
                .andExpect(jsonPath("$.totalGain").value("400000"))
                .andExpect(jsonPath("$.totalLoss").value("1000000"))
                .andExpect(jsonPath("$.lines[0].currency").value("EUR"))
                .andExpect(jsonPath("$.lines[0].rateDate").value("2027-01-31"))
                .andExpect(jsonPath("$.lines[0].difference").value("0"));
        List<Map<String, Object>> feb = entryLines(company, UUID.fromString(february), false);
        assertThat(feb).hasSize(6);
        assertLine(feb.get(4), "635", "600000", "0", null);
        assertLine(feb.get(5), "413", "0", "600000", null);
        assertThat(netOf(company, "413", null, "2027-02-28")).isEqualByComparingTo("0");
        assertThat(netOf(company, "635", null, "2027-02-28")).isEqualByComparingTo("600000");
        assertThat(netOf(company, "112", "USD", "2027-02-28")).isEqualByComparingTo("252000000");
        assertThat(netOf(company, "3411", "USD", "2027-02-28")).isEqualByComparingTo("-101400000");
    }

    @Test
    void aPairWithNoForeignLeftIsClearedAndNonMonetaryAccountsAreLeftAlone() throws Exception {
        Company company = company();
        // Ghi vào 1.000 USD ở 25.000, ghi ra 1.000 USD ở 25.200: 112 USD còn 0 ngoại tệ, VND dư Có 200.000.
        book(company, "2027-01-10", "112", "41111", "25000000", fx("USD", "1000", "25000"), null);
        book(company, "2027-01-25", "6428", "112", "25200000", null, fx("USD", "1000", "25200"));
        // Chi phí trả trước mang ngoại tệ (phi tiền tệ) giữ giá gốc.
        book(company, "2027-01-26", "242", "41111", "5000000", fx("USD", "200", "25000"), null);
        rate(company, "USD", "2027-01-31", "25300", "25450");

        String january = postedRun(company, 2027, 1);

        mvc.perform(get(RUNS + "/" + january).with(company.asMaker()))
                .andExpect(jsonPath("$.lines.length()").value(1))
                .andExpect(jsonPath("$.lines[0].accountCode").value("112"))
                .andExpect(jsonPath("$.lines[0].fxBalance").value("0.000"))
                .andExpect(jsonPath("$.lines[0].appliedRate").value("25450.0000"))
                .andExpect(jsonPath("$.lines[0].difference").value("200000"));
        assertThat(netOf(company, "112", "USD", "2027-01-31")).isEqualByComparingTo("0");
        assertThat(netOf(company, "515", null, "2027-01-31")).isEqualByComparingTo("-200000");
        assertThat(netOf(company, "242", "USD", "2027-01-31")).isEqualByComparingTo("5000000");
    }

    @Test
    void aMissingRateNothingToRevalueOrBadAccountsAreRefused() throws Exception {
        Company company = company();
        mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-REVALUATION-INVALID"));

        book(company, "2027-01-10", "112", "41111", "250000000", fx("USD", "10000", "25000"), null);
        mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-MD-EXCHANGE-RATE-NOT-FOUND"));

        // Tỷ giá đúng bằng tỷ giá ghi sổ: không có chênh lệch.
        rate(company, "USD", "2027-01-31", "25000", "25100");
        mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-REVALUATION-INVALID"));

        mvc.perform(postJson(
                                RUNS,
                                "{\"orgUnitId\":\"" + company.orgUnit()
                                        + "\",\"year\":2027,\"month\":1,\"gainAccount\":\"711\"}")
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("gainAccount"));
    }

    @Test
    void theOrdinaryLedgerPathStillRefusesAdjustmentLinesAndTheRevaluationPathRefusesOrdinaryForeignLines()
            throws Exception {
        Company company = company();
        LedgerPosting adjustment = posting(
                company,
                "2027-01-31",
                List.of(
                        new LedgerLine(
                                "112",
                                new BigDecimal("1000"),
                                BigDecimal.ZERO,
                                null,
                                null,
                                null,
                                null,
                                null,
                                fx("USD", "0", "25000")),
                        new LedgerLine("413", BigDecimal.ZERO, new BigDecimal("1000"), null, null, null, null)));
        assertThatThrownBy(() -> inTenant(company, () -> ledger.post(adjustment)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("MEP-API-VALIDATION"));
        assertThatThrownBy(() -> inTenant(company, () -> ledger.postFxRevaluation(adjustment)))
                .isInstanceOf(IllegalStateException.class);
        LedgerPosting ordinary = posting(
                company,
                "2027-01-31",
                FxRevaluationRun.DOCUMENT_TYPE,
                List.of(
                        new LedgerLine(
                                "112",
                                new BigDecimal("25000"),
                                BigDecimal.ZERO,
                                null,
                                null,
                                null,
                                null,
                                null,
                                fx("USD", "1", "25000")),
                        new LedgerLine("413", BigDecimal.ZERO, new BigDecimal("25000"), null, null, null, null)));
        assertThatThrownBy(() -> inTenant(company, () -> ledger.postFxRevaluation(ordinary)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo("MEP-API-VALIDATION"));
    }

    @Test
    void aNewRateOrBookingAfterTheRunWasComputedMakesItStale() throws Exception {
        Company company = company();
        book(company, "2027-01-10", "112", "41111", "250000000", fx("USD", "10000", "25000"), null);
        rate(company, "USD", "2027-01-31", "25300", "25450");
        MvcResult created = mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalGain").value("3000000"))
                .andReturn();
        String id = idOf(created);

        // Nhập lại tỷ giá cùng ngày (sửa nhập sai): dòng tỷ giá mới thay dòng cũ nên chứng từ cần tính lại.
        rate(company, "USD", "2027-01-31", "25200", "25450");
        mvc.perform(postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-REVALUATION-STALE"));
        MvcResult recalculated = mvc.perform(postJson(RUNS + "/" + id + "/recalculate", "{}")
                        .header("If-Match", etag(created))
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalGain").value("2000000"))
                .andReturn();
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(etag(submitted)).isNotEqualTo(etag(recalculated));

        // Có thêm tiền USD trong tháng sau khi đã trình: duyệt bị từ chối, sổ cái không đổi.
        book(company, "2027-01-20", "112", "41111", "25000000", fx("USD", "1000", "25000"), null);
        mvc.perform(postJson(RUNS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-REVALUATION-STALE"));
        assertThat(netOf(company, "413", null, "2027-01-31")).isEqualByComparingTo("0");
    }

    @Test
    void monthsRunInOrderAndReversalsGoBackwardsWithTwoFactorLogin() throws Exception {
        Company company = company();
        bookSample(company);
        rate(company, "USD", "2027-01-31", "25300", "25450");
        rate(company, "EUR", "2027-01-31", "26800.5", "27200");
        rate(company, "USD", "2027-02-28", "25200", "25350");
        String january = postedRun(company, 2027, 1);
        String february = postedRun(company, 2027, 2);

        mvc.perform(postJson(RUNS + "/" + january + "/reverse", "{}").with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-REVALUATION-INVALID"));
        mvc.perform(postJson(RUNS + "/" + february + "/reverse", "{\"docDate\":\"2027-03-01\"}")
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-REVALUATION-INVALID"));
        String reversal = idOf(
                mvc.perform(postJson(RUNS + "/" + february + "/reverse", "{}").with(company.asMaker()))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.docDate").value("2027-02-28"))
                        .andReturn());
        mvc.perform(postJson(RUNS + "/" + february + "/reverse", "{}").with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALREADY-REVERSED"));
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + reversal + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(postJson(RUNS + "/" + reversal + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(company.tenant(), company.approver(), APPROVER))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        mvc.perform(postJson(RUNS + "/" + reversal + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));

        // Sau khi đảo tháng 2: số dư về như cuối tháng 1, 635 về 0; lập lại tháng 2 được.
        assertThat(netOf(company, "112", "USD", "2027-02-28")).isEqualByComparingTo("253000000");
        assertThat(netOf(company, "635", null, "2027-02-28")).isEqualByComparingTo("0");
        assertThat(netOf(company, "413", null, "2027-02-28")).isEqualByComparingTo("0");
        assertThat(entryLines(company, UUID.fromString(reversal), true)).hasSize(6);
        postedRun(company, 2027, 2);
        assertThat(netOf(company, "635", null, "2027-02-28")).isEqualByComparingTo("600000");
    }

    @Test
    void theMakerCannotApproveAndTheRightPermissionsAreNeeded() throws Exception {
        Company company = company();
        book(company, "2027-01-10", "112", "41111", "250000000", fx("USD", "10000", "25000"), null);
        rate(company, "USD", "2027-01-31", "25300", "25450");
        MvcResult created = mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn();
        String id = idOf(created);
        mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-REVALUATION-INVALID"));
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();

        mvc.perform(postJson(RUNS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), company.maker(), "accounting.fx-revaluation:approve"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));
        mvc.perform(postJson(RUNS, run(company, 2027, 2))
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.fx-revaluation:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS + "/" + id)
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.vat-deduction:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS)
                        .param("from", "2027-01-01")
                        .param("to", "2027-12-31")
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].totalGain").value("3000000"));
        mvc.perform(get(RUNS + "/" + id + "/history").with(company.asMaker())).andExpect(status().isOk());

        // Chứng từ chưa ghi sổ chặn khóa kỳ tháng 1; trả về nháp rồi xóa được.
        LocalDate from = LocalDate.of(2027, 1, 1);
        LocalDate to = LocalDate.of(2027, 1, 31);
        assertThat(inTenant(company, () -> closeCheck.pendingWork(from, to))).isPresent();
        MvcResult returned = mvc.perform(postJson(RUNS + "/" + id + "/return", "{\"comment\":\"Xem lại tỷ giá\"}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(delete(RUNS + "/" + id).header("If-Match", etag(returned)).with(company.asMaker()))
                .andExpect(status().isNoContent());
        assertThat(inTenant(company, () -> closeCheck.pendingWork(from, to))).isEmpty();
    }

    @Test
    void anotherTenantCanNeitherReadNorWriteTheRuns() throws Exception {
        Company company = company();
        book(company, "2027-01-10", "112", "41111", "250000000", fx("USD", "10000", "25000"), null);
        rate(company, "USD", "2027-01-31", "25300", "25450");
        String id = idOf(mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        String[] other = {"accounting.fx-revaluation:read", "accounting.fx-revaluation:approve"};

        mvc.perform(get(RUNS + "/" + id)
                        .with(authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), other))))
                .andExpect(status().isNotFound());
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.fx_revaluation_run_line set difference = 1, revalued_amount = 1 + book_amount"
                                + " where fx_revaluation_run_id = '" + id
                                + "' returning 1) select count(*) from changed"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.fx_revaluation_run set description = 'x' where id = '" + id
                                + "' returning 1) select count(*) from changed"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "insert into acc.fx_revaluation_run (id, tenant_id) values (gen_random_uuid(), '"
                                + company.tenant() + "')"))
                .isEqualTo("42501");
    }

    @Test
    void aReversalCannotBeSubmittedWhileALaterMonthIsStillEffective() throws Exception {
        Company company = company();
        bookSample(company);
        rate(company, "USD", "2027-01-31", "25300", "25450");
        rate(company, "EUR", "2027-01-31", "26800.5", "27200");
        rate(company, "USD", "2027-02-28", "25200", "25350");
        rate(company, "USD", "2027-03-31", "25400", "25550");
        postedRun(company, 2027, 1);
        String february = postedRun(company, 2027, 2);
        String reversal = idOf(
                mvc.perform(postJson(RUNS + "/" + february + "/reverse", "{}").with(company.asMaker()))
                        .andExpect(status().isCreated())
                        .andReturn());
        postedRun(company, 2027, 3);

        mvc.perform(postJson(RUNS + "/" + reversal + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-FX-REVALUATION-INVALID"));
    }

    @Test
    void theOrdinaryLedgerPathCannotReverseARevaluationEntry() throws Exception {
        Company company = company();
        book(company, "2027-01-10", "112", "41111", "250000000", fx("USD", "10000", "25000"), null);
        rate(company, "USD", "2027-01-31", "25300", "25450");
        UUID run = UUID.fromString(postedRun(company, 2027, 1));
        UUID entry = inTenant(
                company,
                () -> ledger.manualEntryOf(FxRevaluationRun.DOCUMENT_TYPE, run).orElseThrow());
        // Ảnh đổi bên đúng của bút toán ACC-FX, ghi qua đường thường: dòng điều chỉnh số ngoại tệ 0 bị từ chối.
        List<LedgerLine> mirror = entryLines(company, run, false).stream()
                .map(row -> new LedgerLine(
                        (String) row.get("account_code"),
                        (BigDecimal) row.get("credit"),
                        (BigDecimal) row.get("debit"),
                        null,
                        null,
                        null,
                        null,
                        null,
                        row.get("currency") == null
                                ? null
                                : new ForeignAmount(
                                        (String) row.get("currency"), (BigDecimal) row.get("fx_amount"), (BigDecimal)
                                                row.get("fx_rate"))))
                .toList();
        LedgerPosting reversal = new LedgerPosting(
                company.orgUnit(),
                LocalDate.parse("2027-01-31"),
                LedgerSource.MANUAL,
                "TEST_ENTRY",
                UUID.randomUUID(),
                null,
                null,
                entry,
                "Đảo bằng đường thường",
                mirror);
        assertThatThrownBy(() -> inTenant(company, () -> ledger.post(reversal))).isInstanceOf(BusinessException.class);
        assertThat(netOf(company, "515", null, "2027-01-31")).isEqualByComparingTo("-3000000");
    }

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2027}")
                        .with(authentication(
                                TestPrincipals.user(tenant, UUID.randomUUID(), "accounting.period:create"))))
                .andExpect(status().isCreated());
        Company draft = new Company(tenant, orgUnit, UUID.randomUUID(), UUID.randomUUID(), new java.util.HashMap<>());
        currency(draft, "USD", "Đô la Mỹ");
        currency(draft, "EUR", "Euro");
        return draft;
    }

    private void currency(Company company, String code, String name) throws Exception {
        MvcResult created = mvc.perform(postJson(
                                "/api/currencies",
                                "{\"code\":\"" + code + "\",\"name\":\"" + name + "\",\"minorUnits\":2}")
                        .with(company.asMaster()))
                .andExpect(status().isCreated())
                .andReturn();
        company.currencies().put(code, idOf(created));
    }

    private void rate(Company company, String currency, String date, String buy, String sell) throws Exception {
        mvc.perform(postJson(
                                "/api/exchange-rates",
                                "{\"currencyId\":\"" + company.currencies().get(currency) + "\",\"rateDate\":\"" + date
                                        + "\",\"buyRate\":\"" + buy + "\",\"sellRate\":\"" + sell + "\"}")
                        .with(company.asMaster()))
                .andExpect(status().isCreated());
    }

    /** Ba phiếu tháng 1/2027 của bộ số liệu tính tay. */
    private void bookSample(Company company) {
        book(company, "2027-01-10", "112", "41111", "250000000", fx("USD", "10000", "25000"), null);
        book(company, "2027-01-15", "112", "41111", "54013747", fx("EUR", "2000.5", "27000.1234"), null);
        book(company, "2027-01-20", "6428", "3411", "100400000", null, fx("USD", "4000", "25100"));
    }

    private static ForeignAmount fx(String currency, String amount, String rate) {
        return new ForeignAmount(currency, new BigDecimal(amount), new BigDecimal(rate));
    }

    /** Ghi {@code Nợ debit / Có credit} số {@code amount} vào sổ cái, mỗi bên có thể mang ngoại tệ (nguồn ghi tay của test). */
    private void book(
            Company company,
            String date,
            String debit,
            String credit,
            String amount,
            ForeignAmount debitFx,
            ForeignAmount creditFx) {
        BigDecimal value = new BigDecimal(amount);
        LedgerPosting posting = posting(
                company,
                date,
                List.of(
                        new LedgerLine(debit, value, BigDecimal.ZERO, null, null, null, null, null, debitFx),
                        new LedgerLine(credit, BigDecimal.ZERO, value, null, null, null, null, null, creditFx)));
        inTenant(company, () -> ledger.post(posting));
    }

    private static LedgerPosting posting(Company company, String date, List<LedgerLine> lines) {
        return posting(company, date, "TEST_ENTRY", lines);
    }

    private static LedgerPosting posting(Company company, String date, String docType, List<LedgerLine> lines) {
        return new LedgerPosting(
                company.orgUnit(),
                LocalDate.parse(date),
                LedgerSource.MANUAL,
                docType,
                UUID.randomUUID(),
                null,
                null,
                null,
                "Thử đánh giá lại ngoại tệ",
                lines);
    }

    private static String run(Company company, int year, int month) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":" + year + ",\"month\":" + month + "}";
    }

    private String postedRun(Company company, int year, int month) throws Exception {
        String id = idOf(mvc.perform(postJson(RUNS, run(company, year, month)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(postJson(RUNS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
        return id;
    }

    private static void assertLine(
            Map<String, Object> line, String account, String debit, String credit, String currency) {
        assertThat(line).containsEntry("account_code", account);
        assertThat((BigDecimal) line.get("debit")).isEqualByComparingTo(debit);
        assertThat((BigDecimal) line.get("credit")).isEqualByComparingTo(credit);
        assertThat(line.get("currency")).isEqualTo(currency);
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
                                select jl.account_code, jl.debit, jl.credit, jl.currency, jl.fx_amount, jl.fx_rate
                                from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                                where je.source_doc_type = 'FX_REVALUATION_RUN' and je.source_doc_id = :d
                                  and (je.reversal_of_id is not null) = :r
                                order by jl.line_no
                                """).param("d", doc).param("r", reversal).query().listOfRows());
    }

    /** Số dư VND (Nợ trừ Có) của tài khoản đến hết ngày {@code asOf}; có {@code currency} thì chỉ các dòng mang ngoại tệ đó. */
    private BigDecimal netOf(Company company, String account, String currency, String asOf) {
        return inTenant(
                company,
                () -> jdbc.sql("""
                                select coalesce(sum(jl.debit) - sum(jl.credit), 0)
                                from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                                where jl.account_code = :a and je.entry_date <= :d
                                  and (cast(:c as text) is null or jl.currency = :c)
                                """)
                        .param("a", account)
                        .param("d", LocalDate.parse(asOf))
                        .param("c", currency)
                        .query(BigDecimal.class)
                        .single());
    }

    private <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
