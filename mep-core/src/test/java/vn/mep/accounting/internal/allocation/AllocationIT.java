package vn.mep.accounting.internal.allocation;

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
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Chi phí chờ phân bổ TK 242 và chạy phân bổ ACC-ALLOC (ADR 0039, mục 6 của đặc tả) trên PostgreSQL thật: chứng từ ghi nhận ghi Nợ
 * 242 và 1331 / Có 331 rồi tạo thẻ; chứng từ chạy phân bổ ghi Nợ 6277 / Có 242 và cộng số đã phân bổ vào thẻ; chạy trùng hay sai
 * thứ tự bị {@code ALLOCATION_STALE}; đảo trả số đã phân bổ về như trước; kiểm tài khoản, mã thẻ, tách nhiệm, cách ly tenant, khóa
 * kỳ. Số liệu tính tay: 36.000.000 + thuế 3.600.000, 12 tháng, mỗi tháng 3.000.000, phân bổ từ 2026-05-01.
 */
@MepWorkerIntegrationTest
class AllocationIT {

    private static final String RECOGNITIONS = "/api/deferred-expense-recognitions";
    private static final String RUNS = "/api/allocation-runs";
    private static final String CARDS = "/api/deferred-expenses";

    private static final String[] REC_MAKER = {
        "accounting.expense-recognition:read",
        "accounting.expense-recognition:create",
        "accounting.deferred-expense:read"
    };
    private static final String[] REC_APPROVER = {
        "accounting.expense-recognition:read", "accounting.expense-recognition:approve"
    };
    private static final String[] RUN_MAKER = {
        "accounting.allocation:read",
        "accounting.allocation:create",
        "accounting.deferred-expense:read",
        "accounting.deferred-expense:update"
    };
    private static final String[] RUN_APPROVER = {"accounting.allocation:read", "accounting.allocation:approve"};
    private static final String[] PARTNER_MAKER = {"masterdata.supplier:create"};
    private static final String[] PARTNER_APPROVER = {"masterdata.supplier:approve"};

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
    DeferredExpenseRecognitionCloseCheck recognitionCloseCheck;

    @Autowired
    AllocationRunCloseCheck runCloseCheck;

    private record Company(UUID tenant, UUID orgUnit, UUID supplier, UUID maker, UUID approver) {

        RequestPostProcessor recMaker() {
            return authentication(TestPrincipals.user(tenant, maker, REC_MAKER));
        }

        RequestPostProcessor recApprover() {
            return authentication(TestPrincipals.user(tenant, approver, REC_APPROVER));
        }

        RequestPostProcessor runMaker() {
            return authentication(TestPrincipals.user(tenant, maker, RUN_MAKER));
        }

        RequestPostProcessor runApprover() {
            return authentication(TestPrincipals.user(tenant, approver, RUN_APPROVER));
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-08-01T03:00:00Z"));
    }

    @Test
    void anApprovedRecognitionPostsTheAmountAndVatAgainstPayableAndCreatesTheCard() throws Exception {
        Company company = company();

        MvcResult created = mvc.perform(postJson(RECOGNITIONS, recognition(company, "CP-001", "36000000", "3600000"))
                        .with(company.recMaker()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.allocationStart").value("2026-05-01"))
                .andReturn();
        String id = idOf(created);
        mvc.perform(postJson(RECOGNITIONS + "/" + id + "/submit", "{}").with(company.recMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        mvc.perform(postJson(RECOGNITIONS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), company.maker(), "accounting.expense-recognition:approve"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));
        mvc.perform(postJson(RECOGNITIONS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.recApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.docNo").value("CPCPB-2026-000001"));

        List<Map<String, Object>> lines =
                entryLines(company, "DEFERRED_EXPENSE_RECOGNITION", UUID.fromString(id), false);
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).containsEntry("account_code", "242");
        assertThat((BigDecimal) lines.get(0).get("debit")).isEqualByComparingTo("36000000");
        assertThat(lines.get(1)).containsEntry("account_code", "1331");
        assertThat((BigDecimal) lines.get(1).get("debit")).isEqualByComparingTo("3600000");
        assertThat(lines.get(2)).containsEntry("account_code", "331").containsEntry("partner_id", company.supplier());
        assertThat((BigDecimal) lines.get(2).get("credit")).isEqualByComparingTo("39600000");

        Map<String, Object> card = card(company, "CP-001");
        assertThat((BigDecimal) card.get("total_amount")).isEqualByComparingTo("36000000");
        assertThat((BigDecimal) card.get("allocated_amount")).isEqualByComparingTo("0");
        assertThat(card.get("allocation_start")).hasToString("2026-05-01");
        assertThat(card.get("recognition_id")).hasToString(id);
        assertThat(card.get("org_unit_id")).isEqualTo(company.orgUnit());
        // Công nợ nhà cung cấp là một khoản mở 331 theo chứng từ ghi nhận.
        assertThat(openAmountOf(company, "DEFERRED_EXPENSE_RECOGNITION", UUID.fromString(id)))
                .isEqualByComparingTo("39600000");

        mvc.perform(get(CARDS).param("size", "10").with(company.recMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].code").value("CP-001"))
                .andExpect(jsonPath("$.items[0].remainingAmount").value("36000000"));
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        company.tenant(),
                        "update acc.deferred_expense_recognition set amount = 1 where id = '" + id + "'"))
                .as("chứng từ đã ghi sổ không sửa được")
                .isEqualTo("MEP02");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, company.tenant(), "delete from acc.deferred_expense where code = 'CP-001'"))
                .as("không xóa cứng thẻ")
                .isEqualTo("42501");
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "select count(*) from acc.deferred_expense where code = 'CP-001'"))
                .as("tenant khác không thấy thẻ")
                .isZero();
    }

    @Test
    void allocationRunPostsTheMonthlyAmountAndAddsItToTheCard() throws Exception {
        Company company = company();
        postedRecognition(company, "CP-002");

        MvcResult created = mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.runMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.docDate").value("2026-05-31"))
                .andExpect(jsonPath("$.totalAmount").value("3000000"))
                .andExpect(jsonPath("$.lines[0].amount").value("3000000"))
                .andExpect(jsonPath("$.lines[0].allocatedBefore").value("0"))
                .andExpect(jsonPath("$.lines[0].expenseAccount").value("6277"))
                .andExpect(jsonPath("$.lines[0].deferredAccount").value("242"))
                .andReturn();
        String may = idOf(created);
        approveRun(company, may);
        assertThat((BigDecimal) card(company, "CP-002").get("allocated_amount")).isEqualByComparingTo("3000000");

        List<Map<String, Object>> lines = entryLines(company, "ALLOCATION_RUN", UUID.fromString(may), false);
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).containsEntry("account_code", "6277").containsEntry("org_unit_id", company.orgUnit());
        assertThat((BigDecimal) lines.get(0).get("debit")).isEqualByComparingTo("3000000");
        assertThat(lines.get(1)).containsEntry("account_code", "242");
        assertThat((BigDecimal) lines.get(1).get("credit")).isEqualByComparingTo("3000000");

        // Tháng kế tiếp chạy tiếp từ số đã ghi sổ.
        String june = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 6)).with(company.runMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value("3000000"))
                .andExpect(jsonPath("$.lines[0].allocatedBefore").value("3000000"))
                .andReturn());
        approveRun(company, june);
        mvc.perform(get(CARDS + "/" + cardId(company, "CP-002")).with(company.runMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allocatedAmount").value("6000000"))
                .andExpect(jsonPath("$.remainingAmount").value("30000000"));
    }

    @Test
    void aMonthWithNothingDueOrAlreadyRunIsRefused() throws Exception {
        Company company = company();
        postedRecognition(company, "CP-003");

        // Tháng 4 là tháng ghi nhận, chưa tới tháng bắt đầu phân bổ.
        mvc.perform(postJson(RUNS, run(company, 2026, 4)).with(company.runMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALLOCATION-INVALID"));
        String may = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.runMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        // Một tháng một chứng từ còn hiệu lực, kể cả khi mới là nháp.
        mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.runMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALLOCATION-INVALID"));
        approveRun(company, may);
        mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.runMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALLOCATION-INVALID"));
        mvc.perform(postJson(RUNS, "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":2026,\"month\":13}")
                        .with(company.runMaker()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aRunComputedBeforeAnotherOneWasPostedIsStaleAndCanBeRecalculated() throws Exception {
        Company company = company();
        postedRecognition(company, "CP-004");

        String may = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.runMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        // Tháng 6 tính khi tháng 5 chưa ghi sổ: bù hai tháng.
        String june = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 6)).with(company.runMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value("6000000"))
                .andReturn());
        MvcResult juneSubmitted = mvc.perform(
                        postJson(RUNS + "/" + june + "/submit", "{}").with(company.runMaker()))
                .andExpect(status().isOk())
                .andReturn();
        approveRun(company, may);

        mvc.perform(postJson(RUNS + "/" + june + "/approve", "{}")
                        .header("If-Match", etag(juneSubmitted))
                        .with(company.runApprover()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALLOCATION-STALE"));
        assertThat((BigDecimal) card(company, "CP-004").get("allocated_amount"))
                .as("duyệt hỏng thì không cộng lần hai")
                .isEqualByComparingTo("3000000");

        MvcResult returned = mvc.perform(
                        postJson(RUNS + "/" + june + "/return", "{\"comment\":\"Tính lại sau tháng 5\"}")
                                .header("If-Match", etag(juneSubmitted))
                                .with(company.runApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn();
        mvc.perform(postJson(RUNS + "/" + june + "/recalculate", "{}")
                        .header("If-Match", etag(returned))
                        .with(company.runMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value("3000000"))
                .andExpect(jsonPath("$.lines[0].allocatedBefore").value("3000000"));
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + june + "/submit", "{}").with(company.runMaker()))
                .andExpect(status().isOk())
                .andReturn();
        // Người đã trả chứng từ về nháp không được duyệt lại (tách nhiệm FULL, ADR 0022): cần người duyệt khác.
        mvc.perform(postJson(RUNS + "/" + june + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.runApprover()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SEPARATION-VIOLATION"));
        mvc.perform(postJson(RUNS + "/" + june + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(authentication(TestPrincipals.user(company.tenant(), UUID.randomUUID(), RUN_APPROVER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
        assertThat((BigDecimal) card(company, "CP-004").get("allocated_amount")).isEqualByComparingTo("6000000");
    }

    @Test
    void reversingARunGivesTheAllocationBackAndAllowsTheMonthToBeRunAgain() throws Exception {
        Company company = company();
        postedRecognition(company, "CP-005");
        String may = postedRun(company, 2026, 5);
        String june = postedRun(company, 2026, 6);

        // Đảo tháng 5 khi tháng 6 đã ghi sổ: thẻ đang có 6.000.000, phiếu đảo cần đúng 3.000.000 nên bị báo cũ.
        String mayReversal = idOf(mvc.perform(postJson(RUNS + "/" + may + "/reverse", "{\"docDate\":\"2026-07-05\"}")
                        .with(company.runMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reversalOfId").value(may))
                .andExpect(jsonPath("$.lines[0].allocatedBefore").value("3000000"))
                .andReturn());
        mvc.perform(postJson(RUNS + "/" + mayReversal + "/submit", "{}").with(company.runMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALLOCATION-STALE"));
        mvc.perform(delete(RUNS + "/" + mayReversal).header("If-Match", "\"0\"").with(company.runMaker()))
                .andExpect(status().isNoContent());

        // Đảo tháng 6 (tháng mới nhất) thì được; tháng 6 đã có phiếu đảo nháp nên không lập thêm.
        String juneReversal = idOf(mvc.perform(postJson(RUNS + "/" + june + "/reverse", "{\"docDate\":\"2026-07-06\"}")
                        .with(company.runMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines[0].allocatedBefore").value("6000000"))
                .andReturn());
        mvc.perform(postJson(RUNS + "/" + june + "/reverse", "{}").with(company.runMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALREADY-REVERSED"));
        // Phiếu đảo không đổi dòng (tính lại bị từ chối).
        mvc.perform(postJson(RUNS + "/" + juneReversal + "/recalculate", "{}")
                        .header("If-Match", "\"0\"")
                        .with(company.runMaker()))
                .andExpect(status().isConflict());
        approveRun(company, juneReversal);

        assertThat((BigDecimal) card(company, "CP-005").get("allocated_amount")).isEqualByComparingTo("3000000");
        List<Map<String, Object>> reversed = entryLines(company, "ALLOCATION_RUN", UUID.fromString(juneReversal), true);
        assertThat(reversed).hasSize(2);
        assertThat(reversed.get(0)).containsEntry("account_code", "6277");
        assertThat((BigDecimal) reversed.get(0).get("credit")).isEqualByComparingTo("3000000");
        assertThat(reversed.get(1)).containsEntry("account_code", "242");
        assertThat((BigDecimal) reversed.get(1).get("debit")).isEqualByComparingTo("3000000");

        // Tháng 6 đã bị đảo nên chạy lại được và lại tính đủ một tháng.
        postedRun(company, 2026, 6);
        assertThat((BigDecimal) card(company, "CP-005").get("allocated_amount")).isEqualByComparingTo("6000000");
    }

    @Test
    void approvingAReversalRunNeedsTwoFactorLoginButAnOrdinaryRunDoesNot() throws Exception {
        Company company = company();
        postedRecognition(company, "CP-006");
        String may = postedRun(company, 2026, 5);
        String reversal = idOf(mvc.perform(postJson(RUNS + "/" + may + "/reverse", "{\"docDate\":\"2026-06-05\"}")
                        .with(company.runMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + reversal + "/submit", "{}").with(company.runMaker()))
                .andExpect(status().isOk())
                .andReturn();

        mvc.perform(postJson(RUNS + "/" + reversal + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(company.tenant(), company.approver(), RUN_APPROVER))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        assertThat((BigDecimal) card(company, "CP-006").get("allocated_amount")).isEqualByComparingTo("3000000");
        mvc.perform(postJson(RUNS + "/" + reversal + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.runApprover()))
                .andExpect(status().isOk());
        assertThat((BigDecimal) card(company, "CP-006").get("allocated_amount")).isEqualByComparingTo("0");
    }

    @Test
    void allocationNeedsTheRightPermissionsAndTheBooksOfTheTenant() throws Exception {
        Company company = company();
        postedRecognition(company, "CP-007");
        String run = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.runMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        mvc.perform(postJson(RUNS, run(company, 2026, 6))
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.allocation:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS + "/" + run)
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.deferred-expense:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(RECOGNITIONS, recognition(company, "CP-008", "1000", "0"))
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.expense-recognition:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS + "/" + run)
                        .with(authentication(TestPrincipals.user(
                                TenantFixtures.TENANT_B, UUID.randomUUID(), "accounting.allocation:read"))))
                .andExpect(status().isNotFound());
        mvc.perform(get(RUNS)
                        .param("from", "2026-01-01")
                        .param("to", "2026-12-31")
                        .with(company.runMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(run));
        mvc.perform(get(RUNS + "/" + run + "/history").with(company.runMaker())).andExpect(status().isOk());
    }

    @Test
    void anotherTenantCanNeitherReadNorWriteTheCardsAndRuns() throws Exception {
        Company company = company();
        postedRecognition(company, "CP-009");
        String run = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.runMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        UUID card = cardId(company, "CP-009");
        String[] other = {
            "accounting.deferred-expense:read", "accounting.deferred-expense:update", "accounting.allocation:approve"
        };

        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.deferred_expense set allocated_amount = 1 where id = '" + card
                                + "' returning 1) select count(*) from changed"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.allocation_run_line set amount = 1 where allocation_run_id = '"
                                + run + "' returning 1) select count(*) from changed"))
                .isZero();
        mvc.perform(put(CARDS + "/" + card)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"0\"")
                        .content("{\"name\":\"X\",\"orgUnitId\":\"" + company.orgUnit()
                                + "\",\"expenseAccount\":\"6277\"}")
                        .with(authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), other))))
                .andExpect(status().isNotFound());
        mvc.perform(postJson(RUNS + "/" + run + "/return", "{\"comment\":\"Thử từ tenant khác\"}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), other))))
                .andExpect(status().isNotFound());
    }

    @Test
    void aCardKeepsItsFiguresButItsNameUnitAndExpenseAccountCanChange() throws Exception {
        Company company = company();
        postedRecognition(company, "CP-010");
        UUID id = cardId(company, "CP-010");

        MvcResult read =
                mvc.perform(get(CARDS + "/" + id).with(company.runMaker())).andReturn();
        mvc.perform(put(CARDS + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", etag(read))
                        .content("{\"name\":\"Bảo hiểm cháy nổ 2026\",\"orgUnitId\":\"" + company.orgUnit()
                                + "\",\"expenseAccount\":\"6427\"}")
                        .with(company.runMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Bảo hiểm cháy nổ 2026"))
                .andExpect(jsonPath("$.expenseAccount").value("6427"))
                .andExpect(jsonPath("$.totalAmount").value("36000000"));
        mvc.perform(put(CARDS + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"99\"")
                        .content("{\"name\":\"X\",\"orgUnitId\":\"" + company.orgUnit()
                                + "\",\"expenseAccount\":\"6277\"}")
                        .with(company.runMaker()))
                .andExpect(status().isConflict());
        mvc.perform(put(CARDS + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"1\"")
                        .content("{\"name\":\"X\",\"orgUnitId\":\"" + company.orgUnit()
                                + "\",\"expenseAccount\":\"152\"}")
                        .with(company.runMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-DEFERRED-EXPENSE-INVALID"));
    }

    @Test
    void anUnpostedDocumentBlocksClosingThePeriodItIsDatedIn() throws Exception {
        Company company = company();
        postedRecognition(company, "CP-011");
        String run = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.runMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        String draft = idOf(mvc.perform(postJson(RECOGNITIONS, recognition(company, "CP-012", "1000", "0"))
                        .with(company.recMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        LocalDate from = LocalDate.of(2026, 4, 1);
        assertThat(inTenant(company, () -> recognitionCloseCheck.pendingWork(from, LocalDate.of(2026, 4, 30))))
                .isPresent();
        assertThat(inTenant(
                        company, () -> runCloseCheck.pendingWork(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31))))
                .isPresent();
        approveRun(company, run);
        assertThat(inTenant(
                        company, () -> runCloseCheck.pendingWork(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31))))
                .isEmpty();
        mvc.perform(delete(RECOGNITIONS + "/" + draft)
                        .header("If-Match", "\"0\"")
                        .with(company.recMaker()))
                .andExpect(status().isNoContent());
        assertThat(inTenant(company, () -> recognitionCloseCheck.pendingWork(from, LocalDate.of(2026, 4, 30))))
                .isEmpty();
    }

    @Test
    void aCardCodeCannotBeUsedTwice() throws Exception {
        Company company = company();
        postedRecognition(company, "CP-013");

        mvc.perform(postJson(RECOGNITIONS, recognition(company, "cp-013", "1000", "0"))
                        .with(company.recMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-DEFERRED-EXPENSE-CODE-TAKEN"));
    }

    @Test
    void aValidationFailureOnRecognitionNamesTheField() throws Exception {
        Company company = company();

        mvc.perform(postJson(
                                RECOGNITIONS,
                                recognition(company, "CP-014", "36000000", "0")
                                        .replace("\"deferredAccount\":\"242\"", "\"deferredAccount\":\"152\""))
                        .with(company.recMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-DEFERRED-EXPENSE-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("deferredAccount"));
        mvc.perform(postJson(
                                RECOGNITIONS,
                                recognition(company, "CP-014", "36000000", "3600000")
                                        .replace(",\"vatAccount\":\"1331\"", ""))
                        .with(company.recMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[0].field").value("vatAccount"));
        mvc.perform(postJson(RECOGNITIONS, recognition(company, "CP-014", "0", "0"))
                        .with(company.recMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[0].field").value("amount"));
        mvc.perform(postJson(
                                RECOGNITIONS,
                                recognition(company, "CP-014", "36000000", "0")
                                        .replace("\"invoiceDate\":\"2026-04-11\"", "\"invoiceDate\":\"2026-04-13\""))
                        .with(company.recMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[0].field").value("invoiceDate"));
        // Tháng bắt đầu phân bổ không được trước tháng ghi nhận (ngày chứng từ 2026-04-12).
        mvc.perform(postJson(
                                RECOGNITIONS,
                                recognition(company, "CP-014", "36000000", "0")
                                        .replace(
                                                "\"allocationStart\":\"2026-05-15\"",
                                                "\"allocationStart\":\"2026-03-20\""))
                        .with(company.recMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[0].field").value("allocationStart"));
    }

    @Test
    void anAccountThatCannotBePostedToIsRefusedBeforeItBreaksEveryLaterRun() throws Exception {
        Company company = company();

        // 627 có con trong danh mục nên không hạch toán được; thẻ mang nó sẽ làm hỏng mọi lần chạy phân bổ.
        String parentExpense = idOf(mvc.perform(postJson(
                                RECOGNITIONS,
                                recognition(company, "CP-015", "1000", "0")
                                        .replace("\"expenseAccount\":\"6277\"", "\"expenseAccount\":\"627\""))
                        .with(company.recMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(RECOGNITIONS + "/" + parentExpense + "/submit", "{}")
                        .with(company.recMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ACCOUNT-NOT-POSTABLE"));
        String unknownUnit = idOf(mvc.perform(postJson(
                                RECOGNITIONS,
                                recognition(company, "CP-016", "1000", "0")
                                        .replace(
                                                "\"cardOrgUnitId\":\"" + company.orgUnit() + "\"",
                                                "\"cardOrgUnitId\":\"" + UUID.randomUUID() + "\""))
                        .with(company.recMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(RECOGNITIONS + "/" + unknownUnit + "/submit", "{}").with(company.recMaker()))
                .andExpect(status().is4xxClientError());
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        company.tenant(),
                        "select count(*) from acc.deferred_expense where code in ('CP-015', 'CP-016')"))
                .isZero();
    }

    private Company company() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        mvc.perform(postJson("/api/fiscal-years", "{\"year\":2026}")
                        .with(authentication(
                                TestPrincipals.user(tenant, UUID.randomUUID(), "accounting.period:create"))))
                .andExpect(status().isCreated());
        String supplier = idOf(mvc.perform(postJson(
                                "/api/suppliers",
                                "{\"code\":\"NCC-CP\",\"name\":\"Công ty bảo hiểm\",\"taxCode\":\"0109990003\","
                                        + "\"paymentTermDays\":30}")
                        .with(authentication(TestPrincipals.user(tenant, UUID.randomUUID(), PARTNER_MAKER))))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson("/api/suppliers/" + supplier + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(TestPrincipals.user(tenant, UUID.randomUUID(), PARTNER_APPROVER))))
                .andExpect(status().isOk());
        return new Company(tenant, orgUnit, UUID.fromString(supplier), UUID.randomUUID(), UUID.randomUUID());
    }

    /** Chứng từ ghi nhận 12 tháng, bắt đầu phân bổ từ giữa tháng 5/2026 (lùi về 2026-05-01), ghi ngày 2026-04-12. */
    private static String recognition(Company company, String code, String amount, String vat) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"2026-04-12\",\"supplierId\":\""
                + company.supplier() + "\",\"invoiceNo\":\"HD-001\",\"invoiceDate\":\"2026-04-11\",\"cardCode\":\""
                + code
                + "\",\"cardName\":\"Bảo hiểm cháy nổ\",\"cardOrgUnitId\":\"" + company.orgUnit()
                + "\",\"deferredAccount\":\"242\",\"expenseAccount\":\"6277\","
                + "\"vatAccount\":\"1331\",\"amount\":\"" + amount + "\",\"vatAmount\":\"" + vat
                + "\",\"periods\":12,\"allocationStart\":\"2026-05-15\",\"description\":\"Bảo hiểm cháy nổ 12 tháng\"}";
    }

    private static String run(Company company, int year, int month) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":" + year + ",\"month\":" + month + "}";
    }

    private String postedRecognition(Company company, String code) throws Exception {
        String id = idOf(mvc.perform(postJson(RECOGNITIONS, recognition(company, code, "36000000", "3600000"))
                        .with(company.recMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(RECOGNITIONS + "/" + id + "/submit", "{}").with(company.recMaker()))
                .andExpect(status().isOk());
        mvc.perform(postJson(RECOGNITIONS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.recApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
        return id;
    }

    private String postedRun(Company company, int year, int month) throws Exception {
        String id = idOf(mvc.perform(postJson(RUNS, run(company, year, month)).with(company.runMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        approveRun(company, id);
        return id;
    }

    private void approveRun(Company company, String id) throws Exception {
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + id + "/submit", "{}").with(company.runMaker()))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(postJson(RUNS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.runApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    private static String etag(MvcResult result) {
        return Objects.requireNonNull(result.getResponse().getHeader("ETag"));
    }

    private String idOf(MvcResult result) throws Exception {
        JsonNode node = json.readTree(result.getResponse().getContentAsString());
        return node.get("id").asString();
    }

    private Map<String, Object> card(Company company, String code) {
        return inTenant(
                company,
                () -> jdbc.sql("select * from acc.deferred_expense where code = :c")
                        .param("c", code)
                        .query()
                        .singleRow());
    }

    private UUID cardId(Company company, String code) {
        return (UUID) card(company, code).get("id");
    }

    private List<Map<String, Object>> entryLines(Company company, String docType, UUID doc, boolean reversal) {
        return inTenant(
                company,
                () -> jdbc.sql("""
                                select jl.account_code, jl.partner_id, jl.org_unit_id, jl.debit, jl.credit
                                from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                                where je.source_doc_type = :t and je.source_doc_id = :d
                                  and (je.reversal_of_id is not null) = :r
                                order by jl.line_no
                                """)
                        .param("t", docType)
                        .param("d", doc)
                        .param("r", reversal)
                        .query()
                        .listOfRows());
    }

    private BigDecimal openAmountOf(Company company, String docType, UUID doc) {
        return inTenant(
                company,
                () -> jdbc.sql(
                                "select open_amount from acc.open_item where source_doc_type = :t and source_doc_id = :d")
                        .param("t", docType)
                        .param("d", doc)
                        .query(BigDecimal.class)
                        .single());
    }

    private <T> T inTenant(Company company, Supplier<T> action) {
        return Objects.requireNonNull(
                TenantFixtures.asTenant(company.tenant(), () -> tx.execute(status -> action.get())));
    }
}
