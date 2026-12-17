package vn.mep.accounting.internal.asset;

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
 * Tài sản cố định và khấu hao (ADR 0038, mục 6 và 4.5 của đặc tả) trên PostgreSQL thật: chứng từ ghi tăng FA-ACQ ghi Nợ 211 và
 * 133 / Có 331 rồi tạo thẻ; chứng từ chạy khấu hao ACC-DEP ghi Nợ 6274 / Có 2141 và cộng hao mòn vào thẻ; chạy trùng hay sai thứ
 * tự bị {@code DEPRECIATION_STALE}; đảo trả hao mòn về như trước; kiểm tài khoản, mã thẻ, tách nhiệm, cách ly tenant, khóa kỳ.
 * Số liệu tính tay: nguyên giá 100.000.000, 36 tháng, mức tháng 2.777.778, bắt đầu khấu hao 2026-05-01.
 */
@MepWorkerIntegrationTest
class FixedAssetIT {

    private static final String ACQUISITIONS = "/api/asset-acquisitions";
    private static final String RUNS = "/api/depreciation-runs";
    private static final String ASSETS = "/api/fixed-assets";

    private static final String[] ACQ_MAKER = {
        "accounting.asset-acquisition:read", "accounting.asset-acquisition:create", "accounting.fixed-asset:read"
    };
    private static final String[] ACQ_APPROVER = {
        "accounting.asset-acquisition:read", "accounting.asset-acquisition:approve"
    };
    private static final String[] DEP_MAKER = {
        "accounting.depreciation:read",
        "accounting.depreciation:create",
        "accounting.fixed-asset:read",
        "accounting.fixed-asset:update"
    };
    private static final String[] DEP_APPROVER = {"accounting.depreciation:read", "accounting.depreciation:approve"};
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
    AssetAcquisitionCloseCheck acquisitionCloseCheck;

    @Autowired
    DepreciationRunCloseCheck runCloseCheck;

    private record Company(UUID tenant, UUID orgUnit, UUID supplier, UUID maker, UUID approver) {

        RequestPostProcessor acqMaker() {
            return authentication(TestPrincipals.user(tenant, maker, ACQ_MAKER));
        }

        RequestPostProcessor acqApprover() {
            return authentication(TestPrincipals.user(tenant, approver, ACQ_APPROVER));
        }

        RequestPostProcessor depMaker() {
            return authentication(TestPrincipals.user(tenant, maker, DEP_MAKER));
        }

        RequestPostProcessor depApprover() {
            return authentication(TestPrincipals.user(tenant, approver, DEP_APPROVER));
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-08-01T03:00:00Z"));
    }

    @Test
    void anApprovedAcquisitionPostsCostAndVatAgainstPayableAndCreatesTheCard() throws Exception {
        Company company = company();

        MvcResult created = mvc.perform(postJson(ACQUISITIONS, acquisition(company, "TS-001", "100000000", "10000000"))
                        .with(company.acqMaker()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.cost").value("100000000"))
                .andReturn();
        String id = idOf(created);
        mvc.perform(postJson(ACQUISITIONS + "/" + id + "/submit", "{}").with(company.acqMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        mvc.perform(postJson(ACQUISITIONS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), company.maker(), "accounting.asset-acquisition:approve"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SELF-APPROVAL"));
        mvc.perform(postJson(ACQUISITIONS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.acqApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"))
                .andExpect(jsonPath("$.docNo").value("TSCD-2026-000001"));

        List<Map<String, Object>> lines = entryLines(company, "ASSET_ACQUISITION", UUID.fromString(id), false);
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).containsEntry("account_code", "211");
        assertThat((BigDecimal) lines.get(0).get("debit")).isEqualByComparingTo("100000000");
        assertThat(lines.get(1)).containsEntry("account_code", "1332");
        assertThat((BigDecimal) lines.get(1).get("debit")).isEqualByComparingTo("10000000");
        assertThat(lines.get(2)).containsEntry("account_code", "331").containsEntry("partner_id", company.supplier());
        assertThat((BigDecimal) lines.get(2).get("credit")).isEqualByComparingTo("110000000");

        Map<String, Object> card = card(company, "TS-001");
        assertThat((BigDecimal) card.get("original_cost")).isEqualByComparingTo("100000000");
        assertThat((BigDecimal) card.get("accumulated_depreciation")).isEqualByComparingTo("0");
        assertThat(card.get("depreciation_start")).hasToString("2026-05-01");
        assertThat(card.get("acquisition_id")).hasToString(id);
        assertThat(card.get("org_unit_id")).isEqualTo(company.orgUnit());
        // Công nợ nhà cung cấp là một khoản mở 331 theo chứng từ ghi tăng.
        assertThat(openAmountOf(company, "ASSET_ACQUISITION", UUID.fromString(id)))
                .isEqualByComparingTo("110000000");

        mvc.perform(get(ASSETS).param("size", "10").with(company.acqMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].code").value("TS-001"))
                .andExpect(jsonPath("$.items[0].netBookValue").value("100000000"));
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        company.tenant(),
                        "update acc.asset_acquisition set cost = 1 where id = '" + id + "'"))
                .as("chứng từ đã ghi sổ không sửa được")
                .isEqualTo("MEP02");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP, company.tenant(), "delete from acc.fixed_asset where code = 'TS-001'"))
                .as("không xóa cứng thẻ tài sản")
                .isEqualTo("42501");
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "select count(*) from acc.fixed_asset where code = 'TS-001'"))
                .as("tenant khác không thấy thẻ")
                .isZero();
    }

    @Test
    void depreciationRunPostsTheMonthlyAmountAndAddsItToTheCard() throws Exception {
        Company company = company();
        postedAcquisition(company, "TS-002");

        MvcResult created = mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.depMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.docDate").value("2026-05-31"))
                .andExpect(jsonPath("$.totalAmount").value("2777778"))
                .andExpect(jsonPath("$.lines[0].amount").value("2777778"))
                .andExpect(jsonPath("$.lines[0].accumulatedBefore").value("0"))
                .andExpect(jsonPath("$.lines[0].expenseAccount").value("6274"))
                .andReturn();
        String may = idOf(created);
        approveRun(company, may);
        assertThat((BigDecimal) card(company, "TS-002").get("accumulated_depreciation"))
                .isEqualByComparingTo("2777778");

        List<Map<String, Object>> lines = entryLines(company, "DEPRECIATION_RUN", UUID.fromString(may), false);
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).containsEntry("account_code", "6274").containsEntry("org_unit_id", company.orgUnit());
        assertThat((BigDecimal) lines.get(0).get("debit")).isEqualByComparingTo("2777778");
        assertThat(lines.get(1)).containsEntry("account_code", "2141");
        assertThat((BigDecimal) lines.get(1).get("credit")).isEqualByComparingTo("2777778");

        // Tháng kế tiếp chạy tiếp từ số đã ghi sổ.
        String june = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 6)).with(company.depMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value("2777778"))
                .andExpect(jsonPath("$.lines[0].accumulatedBefore").value("2777778"))
                .andReturn());
        approveRun(company, june);
        assertThat((BigDecimal) card(company, "TS-002").get("accumulated_depreciation"))
                .isEqualByComparingTo("5555556");
        mvc.perform(get(ASSETS + "/" + cardId(company, "TS-002")).with(company.depMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accumulatedDepreciation").value("5555556"))
                .andExpect(jsonPath("$.netBookValue").value("94444444"));
    }

    @Test
    void aMonthWithNothingDueOrAlreadyRunIsRefused() throws Exception {
        Company company = company();
        postedAcquisition(company, "TS-003");

        // Tháng 4 là tháng đưa vào sử dụng, chưa khấu hao.
        mvc.perform(postJson(RUNS, run(company, 2026, 4)).with(company.depMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-DEPRECIATION-INVALID"));
        String may = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.depMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        // Một tháng một chứng từ còn hiệu lực, kể cả khi mới là nháp.
        mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.depMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-DEPRECIATION-INVALID"));
        approveRun(company, may);
        mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.depMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-DEPRECIATION-INVALID"));
        mvc.perform(postJson(RUNS, "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":2026,\"month\":13}")
                        .with(company.depMaker()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aRunComputedBeforeAnotherOneWasPostedIsStaleAndCanBeRecalculated() throws Exception {
        Company company = company();
        postedAcquisition(company, "TS-004");

        MvcResult mayDraft = mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.depMaker()))
                .andExpect(status().isCreated())
                .andReturn();
        String may = idOf(mayDraft);
        // Tháng 6 tính khi tháng 5 chưa ghi sổ: bù hai tháng.
        MvcResult juneDraft = mvc.perform(postJson(RUNS, run(company, 2026, 6)).with(company.depMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value("5555556"))
                .andReturn();
        String june = idOf(juneDraft);
        MvcResult juneSubmitted = mvc.perform(
                        postJson(RUNS + "/" + june + "/submit", "{}").with(company.depMaker()))
                .andExpect(status().isOk())
                .andReturn();
        approveRun(company, may);

        mvc.perform(postJson(RUNS + "/" + june + "/approve", "{}")
                        .header("If-Match", etag(juneSubmitted))
                        .with(company.depApprover()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-DEPRECIATION-STALE"));
        assertThat((BigDecimal) card(company, "TS-004").get("accumulated_depreciation"))
                .as("duyệt hỏng thì không cộng hao mòn lần hai")
                .isEqualByComparingTo("2777778");

        MvcResult returned = mvc.perform(
                        postJson(RUNS + "/" + june + "/return", "{\"comment\":\"Tính lại sau tháng 5\"}")
                                .header("If-Match", etag(juneSubmitted))
                                .with(company.depApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn();
        MvcResult recalculated = mvc.perform(postJson(RUNS + "/" + june + "/recalculate", "{}")
                        .header("If-Match", etag(returned))
                        .with(company.depMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value("2777778"))
                .andExpect(jsonPath("$.lines[0].accumulatedBefore").value("2777778"))
                .andReturn();
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + june + "/submit", "{}").with(company.depMaker()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(etag(recalculated)).isNotEqualTo(etag(submitted));
        // Người đã trả chứng từ về nháp không được duyệt lại (tách nhiệm FULL, ADR 0022): cần người duyệt khác.
        mvc.perform(postJson(RUNS + "/" + june + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.depApprover()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-SEPARATION-VIOLATION"));
        mvc.perform(postJson(RUNS + "/" + june + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(authentication(TestPrincipals.user(company.tenant(), UUID.randomUUID(), DEP_APPROVER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
        assertThat((BigDecimal) card(company, "TS-004").get("accumulated_depreciation"))
                .isEqualByComparingTo("5555556");
    }

    @Test
    void reversingARunGivesTheDepreciationBackAndAllowsTheMonthToBeRunAgain() throws Exception {
        Company company = company();
        postedAcquisition(company, "TS-005");
        String may = postedRun(company, 2026, 5);
        String june = postedRun(company, 2026, 6);

        // Đảo tháng 5 khi tháng 6 đã ghi sổ: thẻ đang có 5.555.556, phiếu đảo cần đúng 2.777.778 nên bị báo cũ.
        String mayReversal = idOf(mvc.perform(postJson(RUNS + "/" + may + "/reverse", "{\"docDate\":\"2026-07-05\"}")
                        .with(company.depMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reversalOfId").value(may))
                .andExpect(jsonPath("$.lines[0].accumulatedBefore").value("2777778"))
                .andReturn());
        mvc.perform(postJson(RUNS + "/" + mayReversal + "/submit", "{}").with(company.depMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-DEPRECIATION-STALE"));
        mvc.perform(delete(RUNS + "/" + mayReversal).header("If-Match", "\"0\"").with(company.depMaker()))
                .andExpect(status().isNoContent());

        // Đảo tháng 6 (tháng mới nhất) thì được; tháng 6 đã có phiếu đảo nháp nên không lập thêm.
        String juneReversal = idOf(mvc.perform(postJson(RUNS + "/" + june + "/reverse", "{\"docDate\":\"2026-07-06\"}")
                        .with(company.depMaker()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines[0].accumulatedBefore").value("5555556"))
                .andReturn());
        mvc.perform(postJson(RUNS + "/" + june + "/reverse", "{}").with(company.depMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ALREADY-REVERSED"));
        // Phiếu đảo không đổi dòng (tính lại bị từ chối).
        mvc.perform(postJson(RUNS + "/" + juneReversal + "/recalculate", "{}")
                        .header("If-Match", "\"0\"")
                        .with(company.depMaker()))
                .andExpect(status().isConflict());
        approveRun(company, juneReversal);

        assertThat((BigDecimal) card(company, "TS-005").get("accumulated_depreciation"))
                .isEqualByComparingTo("2777778");
        List<Map<String, Object>> reversed =
                entryLines(company, "DEPRECIATION_RUN", UUID.fromString(juneReversal), true);
        assertThat(reversed).hasSize(2);
        assertThat(reversed.get(0)).containsEntry("account_code", "6274");
        assertThat((BigDecimal) reversed.get(0).get("credit")).isEqualByComparingTo("2777778");
        assertThat(reversed.get(1)).containsEntry("account_code", "2141");
        assertThat((BigDecimal) reversed.get(1).get("debit")).isEqualByComparingTo("2777778");

        // Tháng 6 đã bị đảo nên chạy lại được và lại tính đủ một tháng.
        postedRun(company, 2026, 6);
        assertThat((BigDecimal) card(company, "TS-005").get("accumulated_depreciation"))
                .isEqualByComparingTo("5555556");
    }

    @Test
    void depreciationRunNeedsTheRightPermissionsAndTheBooksOfTheTenant() throws Exception {
        Company company = company();
        postedAcquisition(company, "TS-007");
        String run = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.depMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        mvc.perform(postJson(RUNS, run(company, 2026, 6))
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.depreciation:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS + "/" + run)
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.fixed-asset:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(ACQUISITIONS, acquisition(company, "TS-008", "1000", "0"))
                        .with(authentication(TestPrincipals.user(
                                company.tenant(), UUID.randomUUID(), "accounting.asset-acquisition:read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(RUNS + "/" + run)
                        .with(authentication(TestPrincipals.user(
                                TenantFixtures.TENANT_B, UUID.randomUUID(), "accounting.depreciation:read"))))
                .andExpect(status().isNotFound());
        mvc.perform(get(RUNS)
                        .param("from", "2026-01-01")
                        .param("to", "2026-12-31")
                        .with(company.depMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(run));
        mvc.perform(get(RUNS + "/" + run + "/history").with(company.depMaker())).andExpect(status().isOk());
    }

    @Test
    void aCardKeepsItsFiguresButItsNameUnitAndExpenseAccountCanChange() throws Exception {
        Company company = company();
        postedAcquisition(company, "TS-009");
        UUID id = cardId(company, "TS-009");

        MvcResult read =
                mvc.perform(get(ASSETS + "/" + id).with(company.depMaker())).andReturn();
        mvc.perform(put(ASSETS + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", etag(read))
                        .content("{\"name\":\"Máy cắt CNC đời mới\",\"orgUnitId\":\"" + company.orgUnit()
                                + "\",\"expenseAccount\":\"6274\"}")
                        .with(company.depMaker()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Máy cắt CNC đời mới"));
        mvc.perform(put(ASSETS + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"99\"")
                        .content("{\"name\":\"X\",\"orgUnitId\":\"" + company.orgUnit()
                                + "\",\"expenseAccount\":\"6274\"}")
                        .with(company.depMaker()))
                .andExpect(status().isConflict());
        mvc.perform(put(ASSETS + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"1\"")
                        .content("{\"name\":\"X\",\"orgUnitId\":\"" + company.orgUnit()
                                + "\",\"expenseAccount\":\"152\"}")
                        .with(company.depMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ASSET-INVALID"));
    }

    @Test
    void anUnpostedDocumentBlocksClosingThePeriodItIsDatedIn() throws Exception {
        Company company = company();
        postedAcquisition(company, "TS-010");
        String run = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.depMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        String draftAcq = idOf(mvc.perform(postJson(ACQUISITIONS, acquisition(company, "TS-011", "1000", "0"))
                        .with(company.acqMaker()))
                .andExpect(status().isCreated())
                .andReturn());

        LocalDate from = LocalDate.of(2026, 4, 1);
        assertThat(inTenant(company, () -> acquisitionCloseCheck.pendingWork(from, LocalDate.of(2026, 4, 30))))
                .isPresent();
        assertThat(inTenant(
                        company, () -> runCloseCheck.pendingWork(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31))))
                .isPresent();
        approveRun(company, run);
        assertThat(inTenant(
                        company, () -> runCloseCheck.pendingWork(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31))))
                .isEmpty();
        mvc.perform(delete(ACQUISITIONS + "/" + draftAcq)
                        .header("If-Match", "\"0\"")
                        .with(company.acqMaker()))
                .andExpect(status().isNoContent());
        assertThat(inTenant(company, () -> acquisitionCloseCheck.pendingWork(from, LocalDate.of(2026, 4, 30))))
                .isEmpty();
    }

    @Test
    void anAssetCodeCannotBeUsedTwice() throws Exception {
        Company company = company();
        postedAcquisition(company, "TS-012");

        mvc.perform(postJson(ACQUISITIONS, acquisition(company, "ts-012", "1000", "0"))
                        .with(company.acqMaker()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ASSET-CODE-TAKEN"));
    }

    @Test
    void aValidationFailureOnAcquisitionNamesTheField() throws Exception {
        Company company = company();

        mvc.perform(postJson(
                                ACQUISITIONS,
                                acquisition(company, "TS-006", "100000000", "0")
                                        .replace("\"assetAccount\":\"211\"", "\"assetAccount\":\"152\""))
                        .with(company.acqMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ASSET-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("assetAccount"));
        mvc.perform(postJson(
                                ACQUISITIONS,
                                acquisition(company, "TS-006", "100000000", "10000000")
                                        .replace(",\"vatAccount\":\"1332\"", ""))
                        .with(company.acqMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[0].field").value("vatAccount"));
        mvc.perform(postJson(ACQUISITIONS, acquisition(company, "TS-006", "0", "0"))
                        .with(company.acqMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[0].field").value("cost"));
    }

    @Test
    void anAccountThatCannotBePostedToIsRefusedBeforeItBreaksEveryLaterRun() throws Exception {
        Company company = company();

        // 214 và 6274 có con trong danh mục nên không hạch toán được; thẻ mang chúng sẽ làm hỏng mọi lần chạy khấu hao.
        String parentAccumulated = idOf(mvc.perform(postJson(
                                ACQUISITIONS,
                                acquisition(company, "TS-013", "1000", "0")
                                        .replace("\"accumulatedAccount\":\"2141\"", "\"accumulatedAccount\":\"214\""))
                        .with(company.acqMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(ACQUISITIONS + "/" + parentAccumulated + "/submit", "{}")
                        .with(company.acqMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-ACCOUNT-NOT-POSTABLE"));
        String unknownUnit = idOf(mvc.perform(postJson(
                                ACQUISITIONS,
                                acquisition(company, "TS-014", "1000", "0")
                                        .replace(
                                                "\"assetOrgUnitId\":\"" + company.orgUnit() + "\"",
                                                "\"assetOrgUnitId\":\"" + UUID.randomUUID() + "\""))
                        .with(company.acqMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(ACQUISITIONS + "/" + unknownUnit + "/submit", "{}").with(company.acqMaker()))
                .andExpect(status().is4xxClientError());
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        company.tenant(),
                        "select count(*) from acc.fixed_asset where code in ('TS-013', 'TS-014')"))
                .isZero();
        mvc.perform(postJson(
                                ACQUISITIONS,
                                acquisition(company, "TS-015", "1000", "0")
                                        .replace("\"invoiceDate\":\"2026-04-11\"", "\"invoiceDate\":\"2026-04-13\""))
                        .with(company.acqMaker()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[0].field").value("invoiceDate"));
    }

    @Test
    void approvingAReversalRunNeedsTwoFactorLoginButAnOrdinaryRunDoesNot() throws Exception {
        Company company = company();
        postedAcquisition(company, "TS-016");
        String may = postedRun(company, 2026, 5);
        String reversal = idOf(mvc.perform(postJson(RUNS + "/" + may + "/reverse", "{\"docDate\":\"2026-06-05\"}")
                        .with(company.depMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + reversal + "/submit", "{}").with(company.depMaker()))
                .andExpect(status().isOk())
                .andReturn();

        mvc.perform(postJson(RUNS + "/" + reversal + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(authentication(
                                TestPrincipals.userWithoutMfa(company.tenant(), company.approver(), DEP_APPROVER))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        assertThat((BigDecimal) card(company, "TS-016").get("accumulated_depreciation"))
                .isEqualByComparingTo("2777778");
        mvc.perform(postJson(RUNS + "/" + reversal + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.depApprover()))
                .andExpect(status().isOk());
        assertThat((BigDecimal) card(company, "TS-016").get("accumulated_depreciation"))
                .isEqualByComparingTo("0");
    }

    @Test
    void anotherTenantCanNeitherReadNorWriteTheCardsAndRuns() throws Exception {
        Company company = company();
        postedAcquisition(company, "TS-017");
        String run = idOf(mvc.perform(postJson(RUNS, run(company, 2026, 5)).with(company.depMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        UUID card = cardId(company, "TS-017");
        String[] other = {
            "accounting.fixed-asset:read", "accounting.fixed-asset:update", "accounting.depreciation:approve"
        };

        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.fixed_asset set accumulated_depreciation = 1 where id = '" + card
                                + "' returning 1) select count(*) from changed"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "with changed as (update acc.depreciation_run_line set amount = 1 where depreciation_run_id = '"
                                + run + "' returning 1) select count(*) from changed"))
                .isZero();
        mvc.perform(put(ASSETS + "/" + card)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"0\"")
                        .content("{\"name\":\"X\",\"orgUnitId\":\"" + company.orgUnit()
                                + "\",\"expenseAccount\":\"6274\"}")
                        .with(authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), other))))
                .andExpect(status().isNotFound());
        mvc.perform(postJson(RUNS + "/" + run + "/return", "{\"comment\":\"Thử từ tenant khác\"}")
                        .header("If-Match", "\"0\"")
                        .with(authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), other))))
                .andExpect(status().isNotFound());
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
                                "{\"code\":\"NCC-TS\",\"name\":\"Công ty máy móc\",\"taxCode\":\"0109990002\","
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

    /** Chứng từ ghi tăng 100.000.000 + thuế 10.000.000, 36 tháng, đưa vào sử dụng 2026-04-10, ghi ngày 2026-04-12. */
    private static String acquisition(Company company, String code, String cost, String vat) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"docDate\":\"2026-04-12\",\"supplierId\":\""
                + company.supplier() + "\",\"invoiceNo\":\"HD-001\",\"invoiceDate\":\"2026-04-11\",\"assetCode\":\""
                + code
                + "\",\"assetName\":\"Máy cắt CNC\",\"assetOrgUnitId\":\"" + company.orgUnit()
                + "\",\"assetAccount\":\"211\",\"accumulatedAccount\":\"2141\",\"expenseAccount\":\"6274\","
                + "\"vatAccount\":\"1332\",\"cost\":\"" + cost + "\",\"vatAmount\":\"" + vat
                + "\",\"usefulLifeMonths\":36,\"inServiceDate\":\"2026-04-10\",\"description\":\"Mua máy cắt CNC\"}";
    }

    private static String run(Company company, int year, int month) {
        return "{\"orgUnitId\":\"" + company.orgUnit() + "\",\"year\":" + year + ",\"month\":" + month + "}";
    }

    private String postedAcquisition(Company company, String code) throws Exception {
        String id = idOf(mvc.perform(postJson(ACQUISITIONS, acquisition(company, code, "100000000", "10000000"))
                        .with(company.acqMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(ACQUISITIONS + "/" + id + "/submit", "{}").with(company.acqMaker()))
                .andExpect(status().isOk());
        mvc.perform(postJson(ACQUISITIONS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(company.acqApprover()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
        return id;
    }

    private String postedRun(Company company, int year, int month) throws Exception {
        String id = idOf(mvc.perform(postJson(RUNS, run(company, year, month)).with(company.depMaker()))
                .andExpect(status().isCreated())
                .andReturn());
        approveRun(company, id);
        return id;
    }

    private void approveRun(Company company, String id) throws Exception {
        MvcResult submitted = mvc.perform(
                        postJson(RUNS + "/" + id + "/submit", "{}").with(company.depMaker()))
                .andExpect(status().isOk())
                .andReturn();
        mvc.perform(postJson(RUNS + "/" + id + "/approve", "{}")
                        .header("If-Match", etag(submitted))
                        .with(company.depApprover()))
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
                () -> jdbc.sql("select * from acc.fixed_asset where code = :c")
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
