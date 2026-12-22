package vn.mep.accounting.internal.closing;

import static org.assertj.core.api.Assertions.assertThat;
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
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Kết chuyển xác định kết quả kinh doanh ACC-CLOSE (ADR 0042, mục 6 của đặc tả) trên PostgreSQL thật. Bộ số liệu tính tay (ý kiến
 * chuyên môn kế toán, 2026-12-22), năm 2027:
 * <ul>
 *   <li>Tháng 1 (E1–E11): doanh thu 511 800 triệu, giảm trừ 521 20 triệu, 515 5 triệu, 711 8 triệu; giá vốn 632 450 triệu, 635 3
 *       triệu, 6411 20 triệu, 6428 12 triệu, 811 2 triệu, thuế 82111 61,2 triệu. Kết chuyển: Nợ 511 / Có 521 20 triệu, doanh thu thuần
 *       780 triệu vào 911, lãi 244,8 triệu vào 4212; bút toán 22 dòng, cộng 1.606.000.000.</li>
 *   <li>Bổ sung: ghi thêm 25/01 Nợ 112 / Có 511 50 triệu sau khi đã kết chuyển; chứng từ bổ sung Nợ 511 / Có 911 rồi Nợ 911 / Có 4212
 *       50 triệu; 4212 dư Có 294,8 triệu.</li>
 *   <li>Tháng 2 (lỗ): F1–F7, doanh thu thuần 95 triệu, 515 1 triệu, chi phí 127 triệu; lỗ 31 triệu Nợ 4212 / Có 911; bút toán 16 dòng,
 *       cộng 259.000.000; 4212 dư Có 263,8 triệu.</li>
 *   <li>Tháng 3 (8212 dư Có): doanh thu 200 triệu, giá vốn 150 triệu, 82111 10 triệu, 8212 Có 4 triệu; lãi 44 triệu. Tháng 4 (521
 *       lớn hơn doanh thu): chỉ Nợ 521 10 triệu; 511 sau bước giảm trừ dư Nợ, đi Nợ 911 / Có 511, lỗ 10 triệu.</li>
 * </ul>
 */
@MepWorkerIntegrationTest
class ClosingIT {

    private static final String RUNS = "/api/closing-runs";

    private static final String[] MAKER = {"accounting.closing:read", "accounting.closing:create"};
    private static final String[] APPROVER = {"accounting.closing:read", "accounting.closing:approve"};
    private static final String[] CHIEF = {"accounting.period:read", "accounting.period:approve"};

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
    ClosingRunCloseCheck closeCheck;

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
        clock.setInstant(Instant.parse("2027-05-05T03:00:00Z"));
    }

    @Test
    void januaryClosesInThreeStepsThenASupplementThenFebruaryWithALoss() throws Exception {
        Company company = company();
        bookJanuary(company);

        String january = postedRun(company, 2027, 1);
        mvc.perform(get(RUNS + "/" + january).with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.docNo").value(org.hamcrest.Matchers.startsWith("KC-2027-")))
                .andExpect(jsonPath("$.docDate").value("2027-01-31"))
                .andExpect(jsonPath("$.revenueAccount").value("511"))
                .andExpect(jsonPath("$.resultAccount").value("911"))
                .andExpect(jsonPath("$.retainedAccount").value("4212"))
                .andExpect(jsonPath("$.netResult").value("244800000"))
                .andExpect(jsonPath("$.lines.length()").value(11))
                .andExpect(jsonPath("$.lines[0].step").value("DEDUCTION"))
                .andExpect(jsonPath("$.lines[0].accountCode").value("521"))
                .andExpect(jsonPath("$.lines[0].balance").value("20000000"))
                .andExpect(jsonPath("$.lines[0].amount").value("20000000"))
                .andExpect(jsonPath("$.lines[0].targetAccount").value("511"))
                .andExpect(jsonPath("$.lines[1].step").value("RESULT"))
                .andExpect(jsonPath("$.lines[1].accountCode").value("511"))
                .andExpect(jsonPath("$.lines[1].balance").value("-800000000"))
                .andExpect(jsonPath("$.lines[1].amount").value("-780000000"))
                .andExpect(jsonPath("$.lines[1].targetAccount").value("911"))
                .andExpect(jsonPath("$.lines[10].step").value("SUMMARY"))
                .andExpect(jsonPath("$.lines[10].accountCode").value("911"))
                .andExpect(jsonPath("$.lines[10].balance").value("0"))
                .andExpect(jsonPath("$.lines[10].amount").value("-244800000"))
                .andExpect(jsonPath("$.lines[10].targetAccount").value("4212"));

        List<Map<String, Object>> lines = entryLines(company, UUID.fromString(january), false);
        assertThat(lines).hasSize(22);
        assertLine(lines.get(0), "511", "20000000", "0");
        assertLine(lines.get(1), "521", "0", "20000000");
        assertLine(lines.get(2), "511", "780000000", "0");
        assertLine(lines.get(3), "911", "0", "780000000");
        assertLine(lines.get(4), "515", "5000000", "0");
        assertLine(lines.get(5), "911", "0", "5000000");
        assertLine(lines.get(6), "711", "8000000", "0");
        assertLine(lines.get(7), "911", "0", "8000000");
        assertLine(lines.get(8), "911", "450000000", "0");
        assertLine(lines.get(9), "632", "0", "450000000");
        assertLine(lines.get(10), "911", "3000000", "0");
        assertLine(lines.get(11), "635", "0", "3000000");
        assertLine(lines.get(12), "911", "20000000", "0");
        assertLine(lines.get(13), "6411", "0", "20000000");
        assertLine(lines.get(14), "911", "12000000", "0");
        assertLine(lines.get(15), "6428", "0", "12000000");
        assertLine(lines.get(16), "911", "2000000", "0");
        assertLine(lines.get(17), "811", "0", "2000000");
        assertLine(lines.get(18), "911", "61200000", "0");
        assertLine(lines.get(19), "82111", "0", "61200000");
        assertLine(lines.get(20), "911", "244800000", "0");
        assertLine(lines.get(21), "4212", "0", "244800000");
        assertThat(sum(lines, "debit")).isEqualByComparingTo("1606000000");
        assertThat(sum(lines, "credit")).isEqualByComparingTo("1606000000");
        assertThat(entrySource(company, UUID.fromString(january))).isEqualTo("CLOSING");
        for (String account :
                List.of("511", "521", "515", "711", "632", "635", "6411", "6428", "811", "82111", "911")) {
            assertThat(netOf(company, account, "2027-01-31")).as(account).isEqualByComparingTo("0");
        }
        assertThat(netOf(company, "4212", "2027-01-31")).isEqualByComparingTo("-244800000");
        LocalDate from = LocalDate.of(2027, 1, 1);
        LocalDate to = LocalDate.of(2027, 1, 31);
        assertThat(inTenant(company, () -> closeCheck.pendingWork(from, to))).isEmpty();

        // Ghi thêm doanh thu ngày 25/01 sau khi đã kết chuyển: khóa kỳ tháng 1 và kết chuyển tháng 2 đều bị chặn.
        book(company, "2027-01-25", "112", "511", "50000000");
        assertThat(inTenant(company, () -> closeCheck.pendingWork(from, to)))
                .hasValueSatisfying(text -> assertThat(text).contains("511"));
        bookFebruary(company);
        mvc.perform(postJson(RUNS, run(company, 2027, 2)).with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLOSING-INVALID"));

        String supplement = postedRun(company, 2027, 1);
        List<Map<String, Object>> extra = entryLines(company, UUID.fromString(supplement), false);
        assertThat(extra).hasSize(4);
        assertLine(extra.get(0), "511", "50000000", "0");
        assertLine(extra.get(1), "911", "0", "50000000");
        assertLine(extra.get(2), "911", "50000000", "0");
        assertLine(extra.get(3), "4212", "0", "50000000");
        assertThat(netOf(company, "4212", "2027-01-31")).isEqualByComparingTo("-294800000");
        assertThat(inTenant(company, () -> closeCheck.pendingWork(from, to))).isEmpty();

        String february = postedRun(company, 2027, 2);
        mvc.perform(get(RUNS + "/" + february).with(company.asMaker()))
                .andExpect(jsonPath("$.docDate").value("2027-02-28"))
                .andExpect(jsonPath("$.netResult").value("-31000000"));
        List<Map<String, Object>> loss = entryLines(company, UUID.fromString(february), false);
        assertThat(loss).hasSize(16);
        assertLine(loss.get(0), "511", "5000000", "0");
        assertLine(loss.get(1), "521", "0", "5000000");
        assertLine(loss.get(2), "511", "95000000", "0");
        assertLine(loss.get(3), "911", "0", "95000000");
        assertLine(loss.get(14), "4212", "31000000", "0");
        assertLine(loss.get(15), "911", "0", "31000000");
        assertThat(sum(loss, "debit")).isEqualByComparingTo("259000000");
        assertThat(netOf(company, "911", "2027-02-28")).isEqualByComparingTo("0");
        assertThat(netOf(company, "4212", "2027-02-28")).isEqualByComparingTo("-263800000");

        // Khóa kỳ theo thứ tự: tháng 1 và tháng 2 đã kết chuyển xong nên khóa được.
        closePeriod(company, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));
        closePeriod(company, 2).andExpect(status().isOk());
    }

    @Test
    void creditBalancesDeferredTaxAndReturnsLargerThanRevenueFollowTheSign() throws Exception {
        Company company = company();
        book(company, "2027-03-10", "112", "511", "200000000");
        book(company, "2027-03-20", "632", "155", "150000000");
        book(company, "2027-03-31", "82111", "3334", "10000000");
        book(company, "2027-03-31", "243", "8212", "4000000");

        String march = postedRun(company, 2027, 3);
        List<Map<String, Object>> lines = entryLines(company, UUID.fromString(march), false);
        assertThat(lines).hasSize(10);
        assertLine(lines.get(0), "511", "200000000", "0");
        assertLine(lines.get(1), "911", "0", "200000000");
        assertLine(lines.get(2), "911", "150000000", "0");
        assertLine(lines.get(3), "632", "0", "150000000");
        assertLine(lines.get(4), "911", "10000000", "0");
        assertLine(lines.get(5), "82111", "0", "10000000");
        assertLine(lines.get(6), "8212", "4000000", "0");
        assertLine(lines.get(7), "911", "0", "4000000");
        assertLine(lines.get(8), "911", "44000000", "0");
        assertLine(lines.get(9), "4212", "0", "44000000");
        assertThat(sum(lines, "debit")).isEqualByComparingTo("408000000");

        book(company, "2027-04-10", "521", "112", "10000000");
        String april = postedRun(company, 2027, 4);
        mvc.perform(get(RUNS + "/" + april).with(company.asMaker()))
                .andExpect(jsonPath("$.netResult").value("-10000000"))
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.lines[1].accountCode").value("511"))
                .andExpect(jsonPath("$.lines[1].balance").value("0"))
                .andExpect(jsonPath("$.lines[1].amount").value("10000000"));
        List<Map<String, Object>> returns = entryLines(company, UUID.fromString(april), false);
        assertThat(returns).hasSize(6);
        assertLine(returns.get(0), "511", "10000000", "0");
        assertLine(returns.get(1), "521", "0", "10000000");
        assertLine(returns.get(2), "911", "10000000", "0");
        assertLine(returns.get(3), "511", "0", "10000000");
        assertLine(returns.get(4), "4212", "10000000", "0");
        assertLine(returns.get(5), "911", "0", "10000000");
        assertThat(netOf(company, "4212", "2027-04-30")).isEqualByComparingTo("-34000000");
    }

    @Test
    void aNewBookingMakesTheDraftStaleOnlyOneDraftPerMonthAndEmptyMonthsAreRefused() throws Exception {
        Company company = company();
        book(company, "2027-01-05", "112", "511", "500000000");
        mvc.perform(postJson(RUNS, run(company, 2027, 2)).with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLOSING-INVALID"));
        mvc.perform(postJson(
                                RUNS,
                                "{\"orgUnitId\":\"" + company.orgUnit()
                                        + "\",\"year\":2027,\"month\":1,\"revenueAccount\":\"512\",\"retainedAccount\":\"421\"}")
                        .with(company.asMaker()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors.length()").value(2));

        MvcResult created = mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.netResult").value("500000000"))
                .andReturn();
        String id = idOf(created);
        mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLOSING-INVALID"));

        book(company, "2027-01-20", "6428", "112", "30000000");
        mvc.perform(postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLOSING-STALE"));
        MvcResult recalculated = mvc.perform(postJson(RUNS + "/" + id + "/recalculate", "{}")
                        .header("If-Match", etag(created))
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.netResult").value("470000000"))
                .andReturn();
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();
        // Bút toán ghi xen giữa lúc trình và lúc duyệt: duyệt bị chặn, không ghi sổ.
        book(company, "2027-01-21", "112", "515", "1000000");
        mvc.perform(postJson(RUNS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLOSING-STALE"));
        assertThat(netOf(company, "911", "2027-01-31")).isEqualByComparingTo("0");
        assertThat(netOf(company, "511", "2027-01-31")).isEqualByComparingTo("-500000000");
        assertThat(etag(recalculated)).isNotEqualTo(etag(created));

        // Chứng từ chờ duyệt chặn khóa kỳ; trả về, xóa, lập lại thì ghi sổ được và tháng không còn gì để kết chuyển.
        LocalDate from = LocalDate.of(2027, 1, 1);
        LocalDate to = LocalDate.of(2027, 1, 31);
        assertThat(inTenant(company, () -> closeCheck.pendingWork(from, to)))
                .hasValueSatisfying(text -> assertThat(text).contains("chứng từ kết chuyển chưa ghi sổ"));
        MvcResult returned = mvc.perform(postJson(RUNS + "/" + id + "/return", "{\"comment\":\"Tính lại\"}")
                        .header("If-Match", etag(submitted))
                        .with(company.asApprover()))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(delete(RUNS + "/" + id).header("If-Match", etag(returned)).with(company.asMaker()))
                .andExpect(status().isNoContent());
        postedRun(company, 2027, 1);
        mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLOSING-INVALID"));
    }

    @Test
    void aReversalNeedsTwoFactorLoginPutsBalancesBackAndBlocksTheClose() throws Exception {
        Company company = company();
        book(company, "2027-01-05", "112", "511", "500000000");
        book(company, "2027-01-06", "632", "155", "300000000");
        String january = postedRun(company, 2027, 1);
        book(company, "2027-02-05", "112", "511", "10000000");
        String february = postedRun(company, 2027, 2);

        mvc.perform(postJson(RUNS + "/" + january + "/reverse", "{\"docDate\":\"2027-02-01\"}")
                        .with(company.asMaker()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CLOSING-INVALID"));
        // Đảo tháng 1 khi tháng 2 đã kết chuyển: không bị chặn theo thứ tự tháng.
        String reversal = idOf(
                mvc.perform(postJson(RUNS + "/" + january + "/reverse", "{}").with(company.asMaker()))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.docDate").value("2027-01-31"))
                        .andReturn());
        mvc.perform(postJson(RUNS + "/" + january + "/reverse", "{}").with(company.asMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALREADY-REVERSED"));
        mvc.perform(postJson(RUNS + "/" + february + "/reverse", "{}").with(company.asMaker()))
                .andExpect(status().isCreated());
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

        assertThat(entryLines(company, UUID.fromString(reversal), true)).hasSize(6);
        assertThat(netOf(company, "511", "2027-01-31")).isEqualByComparingTo("-500000000");
        assertThat(netOf(company, "632", "2027-01-31")).isEqualByComparingTo("300000000");
        assertThat(netOf(company, "911", "2027-01-31")).isEqualByComparingTo("0");
        assertThat(netOf(company, "4212", "2027-01-31")).isEqualByComparingTo("0");
        closePeriod(company, 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-PERIOD-HAS-PENDING"));

        // Kết chuyển lại tháng 1 thì khóa được.
        postedRun(company, 2027, 1);
        assertThat(netOf(company, "4212", "2027-01-31")).isEqualByComparingTo("-200000000");
        closePeriod(company, 1).andExpect(status().isOk());
    }

    @Test
    void theMakerCannotApproveAndTheRightPermissionsAreNeeded() throws Exception {
        Company company = company();
        book(company, "2027-01-05", "112", "511", "500000000");
        String id = idOf(mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + id + "/submit", "{}").with(company.asMaker()))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(postJson(RUNS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(authentication(
                                TestPrincipals.user(company.tenant(), company.maker(), "accounting.closing:approve"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));
        mvc.perform(postJson(RUNS, run(company, 2027, 2))
                        .with(authentication(
                                TestPrincipals.user(company.tenant(), UUID.randomUUID(), "accounting.closing:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS + "/" + id)
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.fx-revaluation:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS)
                        .param("from", "2027-01-01")
                        .param("to", "2027-12-31")
                        .with(company.asMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].netResult").value("500000000"));
        mvc.perform(get(RUNS + "/" + id + "/history").with(company.asMaker())).andExpect(status().isOk());
    }

    @Test
    void twoConcurrentCreationsForTheSameMonthLeaveOneUnpostedRun() throws Exception {
        Company company = company();
        book(company, "2027-01-05", "112", "511", "500000000");
        RequestPostProcessor maker = company.asMaker();

        // Không ràng buộc database nào chặn hai chứng từ chưa ghi sổ cùng tháng: chỉ khóa xếp hàng của dịch vụ giữ bất
        // biến này.
        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(maker))
                        .andReturn()
                        .getResponse());

        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getStatus())
                .containsExactlyInAnyOrder(201, 422);
        assertThat(AsTenantUser.count(
                        MepPostgres.OWNER,
                        company.tenant(),
                        "select count(*) from acc.closing_run where status = 'DRAFT'"))
                .isEqualTo(1L);
    }

    @Test
    void anotherTenantCanNeitherReadNorWriteTheRuns() throws Exception {
        Company company = company();
        book(company, "2027-01-05", "112", "511", "500000000");
        String id = idOf(mvc.perform(postJson(RUNS, run(company, 2027, 1)).with(company.asMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        mvc.perform(get(RUNS + "/" + id)
                        .with(authentication(
                                TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), APPROVER))))
                .andExpect(status().isNotFound());
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.closing_run_line set amount = 1 where closing_run_id = '" + id
                                + "' returning 1) select count(*) from changed"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.closing_run set description = 'x' where id = '" + id
                                + "' returning 1) select count(*) from changed"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "insert into acc.closing_run (id, tenant_id) values (gen_random_uuid(), '" + company.tenant()
                                + "')"))
                .isEqualTo("42501");
    }

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2027}")
                        .with(authentication(
                                TestPrincipals.user(tenant, UUID.randomUUID(), "accounting.period:create"))))
                .andExpect(status().isCreated());
        return new Company(tenant, orgUnit, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    /** Phát sinh tháng 1/2027 của bộ số liệu tính tay (E1–E11). */
    private void bookJanuary(Company company) {
        book(company, "2027-01-05", "112", "511", "500000000");
        book(company, "2027-01-10", "112", "511", "300000000");
        book(company, "2027-01-12", "521", "112", "20000000");
        book(company, "2027-01-15", "112", "515", "5000000");
        book(company, "2027-01-18", "112", "711", "8000000");
        book(company, "2027-01-20", "632", "155", "450000000");
        book(company, "2027-01-22", "635", "112", "3000000");
        book(company, "2027-01-25", "6411", "334", "20000000");
        book(company, "2027-01-26", "6428", "112", "12000000");
        book(company, "2027-01-27", "811", "112", "2000000");
        book(company, "2027-01-31", "82111", "3334", "61200000");
    }

    /** Phát sinh tháng 2/2027 (F1–F7). */
    private void bookFebruary(Company company) {
        book(company, "2027-02-10", "112", "511", "100000000");
        book(company, "2027-02-12", "521", "112", "5000000");
        book(company, "2027-02-14", "112", "515", "1000000");
        book(company, "2027-02-20", "632", "155", "90000000");
        book(company, "2027-02-25", "6411", "334", "20000000");
        book(company, "2027-02-26", "6428", "112", "15000000");
        book(company, "2027-02-27", "635", "112", "2000000");
    }

    /** Ghi {@code Nợ debit / Có credit} số {@code amount} vào sổ cái (nguồn ghi tay của test). */
    private void book(Company company, String date, String debit, String credit, String amount) {
        BigDecimal value = new BigDecimal(amount);
        LedgerPosting posting = new LedgerPosting(
                company.orgUnit(),
                LocalDate.parse(date),
                LedgerSource.MANUAL,
                "TEST_ENTRY",
                UUID.randomUUID(),
                null,
                null,
                null,
                "Thử kết chuyển",
                List.of(
                        new LedgerLine(debit, value, BigDecimal.ZERO, null, null, null, null),
                        new LedgerLine(credit, BigDecimal.ZERO, value, null, null, null, null)));
        inTenant(company, () -> ledger.post(posting));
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

    /** Khóa kỳ tháng {@code month}/2027 bằng kế toán trưởng (có MFA). */
    private org.springframework.test.web.servlet.ResultActions closePeriod(Company company, int month)
            throws Exception {
        JsonNode periods = json.readTree(
                mvc.perform(get("/api/fiscal-periods").param("year", "2027").with(company.asChief()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
        JsonNode period = periods.get(month - 1);
        return mvc.perform(postJson("/api/fiscal-periods/" + period.get("id").asString() + "/close", "{}")
                .header("If-Match", "\"" + period.get("version").asLong() + "\"")
                .with(company.asChief()));
    }

    private static void assertLine(Map<String, Object> line, String account, String debit, String credit) {
        assertThat(line).containsEntry("account_code", account);
        assertThat((BigDecimal) line.get("debit")).isEqualByComparingTo(debit);
        assertThat((BigDecimal) line.get("credit")).isEqualByComparingTo(credit);
    }

    private static BigDecimal sum(List<Map<String, Object>> lines, String column) {
        return lines.stream().map(line -> (BigDecimal) line.get(column)).reduce(BigDecimal.ZERO, BigDecimal::add);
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
                                where je.source_doc_type = 'CLOSING_RUN' and je.source_doc_id = :d
                                  and (je.reversal_of_id is not null) = :r
                                order by jl.line_no
                                """).param("d", doc).param("r", reversal).query().listOfRows());
    }

    private String entrySource(Company company, UUID doc) {
        return inTenant(
                company,
                () -> jdbc.sql(
                                "select source_type from acc.journal_entry where source_doc_id = :d and reversal_of_id is null")
                        .param("d", doc)
                        .query(String.class)
                        .single());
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
