package vn.mep.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.count.StockCount;
import vn.mep.inventory.internal.count.StockCountLine;
import vn.mep.inventory.internal.count.StockCountService;
import vn.mep.inventory.internal.movement.OverheadUse;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.inventory.internal.stock.CostingMethod;
import vn.mep.inventory.internal.stock.CostingPolicyService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.item.Item;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.approval.ApprovalFlowService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.iam.AccessService;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.CostingFixtures;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * GĐ 2 lát 5b (thiết kế GĐ 2 mục 4.6, 4.7, 19) trên PostgreSQL thật: xuất dùng chung INV-OH (chi phí thẳng, qua 242 tạo thẻ cùng
 * transaction với bút toán, đảo), kiểm kê {@code KK-} hai cấp bắt buộc có luồng, số hệ thống đã cũ bị từ chối, hàng thiếu và thừa tính
 * tay theo bình quân và FIFO, INV-ADJ vào 1381 và 3381.
 */
@MepWorkerIntegrationTest
class StockCountAndOverheadIT {

    private static final Instant NOW = Instant.parse("2026-06-15T03:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);

    private static final String[] KEEPER = {
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update",
        "inventory.stock-count:read",
        "inventory.stock-count:create",
        "inventory.cost:read"
    };
    private static final String[] APPROVER = {
        "inventory.stock-move:read",
        "inventory.stock-move:approve",
        "inventory.stock-count:read",
        "inventory.stock-count:approve",
        "inventory.cost:read"
    };
    private static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.item:read",
        "masterdata.item:update",
        "masterdata.warehouse:create",
        "accounting.period:create",
        "inventory.costing-policy:read",
        "inventory.costing-policy:update",
        "platform.role:create",
        "platform.user:create",
        "platform.user-role:create",
        "platform.approval-flow:create"
    };

    @Autowired
    StockCountService counts;

    @Autowired
    StockMoveService moves;

    @Autowired
    CostingPolicyService policies;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    ApprovalFlowService flows;

    @Autowired
    AccessService access;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    DocumentIntegrityJob integrityJob;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private record Company(
            UUID tenant,
            UUID org,
            UUID expenseOrg,
            UUID uom,
            UUID raw,
            UUID tool,
            UUID goods,
            UUID serialItem,
            UUID warehouse,
            UUID consignment,
            UUID keeper,
            UUID chief,
            UUID director) {}

    @BeforeEach
    void setUp() {
        clock.setInstant(NOW);
    }

    // ---- xuất dùng chung ----

    @Test
    void overheadIssueDebitsTheExpenseAccountOfTheConsumingUnitAndItsReversalMirrorsIt() {
        Company c = company("OH", true);
        // Số tay của bộ số liệu GĐ 2: 950 cái giá trị 19.000.000, xuất 100 là 2.000.000.
        postMove(c, opening(c, c.raw(), "950", "20000"));
        StockMove issue =
                postMove(c, overhead(c, c.raw(), "100", new OverheadUse("6422", c.expenseOrg(), null, null, null)));
        assertThat(issue.getDocNo()).startsWith("PXK-2026-");
        drain();

        assertThat(entry(c, "INV-OH", issue.requireId()))
                .containsExactlyInAnyOrder("6422 " + c.expenseOrg() + " 2000000", "152 " + c.org() + " -2000000");

        StockMove draft = as(c, c.keeper(), () -> moves.reverse(issue.requireId(), DAY, "Xuất nhầm"), KEEPER);
        as(c, c.keeper(), () -> moves.submit(draft.requireId(), null), KEEPER);
        StockMove reversal = as(c, c.chief(), () -> moves.approve(draft.requireId(), 1, null, null), APPROVER);
        assertThat(reversal.getStatus()).isEqualTo(DocumentStatus.POSTED);
        drain();
        assertThat(entry(c, "INV-OH-REV", reversal.requireId()))
                .containsExactlyInAnyOrder("6422 " + c.expenseOrg() + " -2000000", "152 " + c.org() + " 2000000");
        assertBalance(c, c.raw(), "950", "19000000");
        assertNoIntegrityIssue(c);
    }

    @Test
    void aCountOfAMonthWhoseCostingIsClosedCannotBePosted() {
        Company c = company("CK", true);
        postMove(c, opening(c, c.raw(), "10", "20000"));
        StockCount submitted = countAndSubmit(c, createCount(c), line(c.raw(), "9"));
        StockCount afterChief = as(c, c.chief(), () -> approve(submitted.requireId(), submitted), APPROVER);
        inTenant(c, () -> {
            CostingFixtures.closeMonth(jdbc, c.tenant(), YearMonth.from(DAY));
            return true;
        });
        assertThatThrownBy(() -> as(c, c.director(), () -> approve(submitted.requireId(), afterChief), APPROVER))
                .satisfies(e -> assertCode(e, AccountingErrorCode.COSTING_CLOSED));
        assertBalance(c, c.raw(), "10", "200000");
    }

    @Test
    void issuingToolsThrough242CreatesTheAllocationCardWithTheEntryAndCannotBeReversed() throws Exception {
        Company c = company("CC", true);
        postMove(c, opening(c, c.tool(), "10", "1200000"));
        OverheadUse use = new OverheadUse("242", c.expenseOrg(), 12, LocalDate.of(2026, 7, 1), "6423");
        StockMove issue = postMove(c, overhead(c, c.tool(), "2", use));
        drain();

        assertThat(entry(c, "INV-OH", issue.requireId()))
                .containsExactlyInAnyOrder("242 " + c.expenseOrg() + " 2400000", "153 " + c.org() + " -2400000");
        assertThat(cards(c)).singleElement().satisfies(card -> {
            assertThat(card.get("code")).isEqualTo(issue.getDocNo() + "-1");
            assertThat(card.get("source_doc_id")).isEqualTo(issue.requireId());
            assertThat(card.get("source_doc_type")).isEqualTo("STOCK_ISSUE");
            assertThat(card.get("org_unit_id")).isEqualTo(c.expenseOrg());
            assertThat(card.get("expense_account")).isEqualTo("6423");
            assertThat((BigDecimal) card.get("total_amount")).isEqualByComparingTo("2400000");
            assertThat(card.get("periods")).isEqualTo(12);
        });
        mvc.perform(get("/api/deferred-expenses")
                        .with(authentication(
                                TestPrincipals.user(c.tenant(), c.keeper(), "accounting.deferred-expense:read"))))
                .andExpect(jsonPath("$.items[0].sourceDocType").value("STOCK_ISSUE"))
                .andExpect(jsonPath("$.items[0].sourceDocId")
                        .value(issue.requireId().toString()));

        assertThatThrownBy(() -> as(c, c.keeper(), () -> moves.reverse(issue.requireId(), DAY, "Nhầm"), KEEPER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.NOT_REVERSIBLE));
        // Handler chạy lại không tạo thẻ hay bút toán thứ hai.
        drain();
        assertThat(cards(c)).hasSize(1);
        assertNoIntegrityIssue(c);
    }

    @Test
    void aCardThatCannotBeCreatedLeavesTheEventInTheErrorQueueWithoutAnyEntry() {
        Company c = company("CE", true);
        postMove(c, opening(c, c.tool(), "10", "1000"));
        // 6429 không có trong danh mục nên tháng phân bổ sẽ không hạch toán được: chặn từ lúc ghi nhận.
        StockMove issue = postMove(
                c,
                overhead(
                        c, c.tool(), "1", new OverheadUse("242", c.expenseOrg(), 3, LocalDate.of(2026, 7, 1), "6429")));
        drain();
        Map<String, Object> event = inTenant(
                c,
                () -> jdbc.sql("select status, error_code from acc.posting_event where document_id = :d")
                        .param("d", issue.requireId())
                        .query()
                        .singleRow());
        assertThat(event.get("status")).isEqualTo("ERROR");
        assertThat(event.get("error_code")).isEqualTo("MEP-ACC-ACCOUNT-NOT-POSTABLE");
        assertThat(entry(c, "INV-OH", issue.requireId())).isEmpty();
        assertThat(cards(c)).isEmpty();
    }

    @Test
    void overheadLinesNeedAnExpenseAccountAToolOrMaterialAndACompleteSchedule() {
        Company c = company("OV", true);
        OverheadUse plain = new OverheadUse("6422", c.expenseOrg(), null, null, null);
        assertInvalidMove(c, overhead(c, c.raw(), "1", null));
        assertInvalidMove(c, overhead(c, c.goods(), "1", plain));
        assertInvalidMove(c, overhead(c, c.raw(), "1", new OverheadUse("632", c.expenseOrg(), null, null, null)));
        assertInvalidMove(c, overhead(c, c.raw(), "1", new OverheadUse("242", c.expenseOrg(), null, null, null)));
        assertInvalidMove(c, overhead(c, c.raw(), "1", new OverheadUse("6422", c.expenseOrg(), 12, DAY, "6422")));
        assertInvalidMove(
                c,
                overhead(
                        c, c.raw(), "1", new OverheadUse("242", c.expenseOrg(), 12, LocalDate.of(2026, 5, 1), "6422")));
        assertInvalidMove(c, overhead(c, c.raw(), "1", new OverheadUse("6422", UUID.randomUUID(), null, null, null)));
        assertInvalidMove(
                c,
                new StockMoveService.ManualInput(
                        MoveType.OVERHEAD,
                        DAY,
                        c.consignment(),
                        null,
                        null,
                        List.of(moveLine(c, c.raw(), "1", null, plain))));
    }

    // ---- kiểm kê ----

    @Test
    void shortageAndSurplusAdjustTheStockAfterTwoApprovalsAndPostToTheSuspenseAccounts() {
        Company c = company("KK", true);
        // 850 cái giá trị 17.000.000: thiếu 5 là 100.000. CCDC 10 cái 10.000: thừa 2 là 2.000.
        postMove(c, opening(c, c.raw(), "850", "20000"));
        postMove(c, opening(c, c.tool(), "10", "1000"));

        StockCount draft = createCount(c);
        assertThat(draft.sortedLines()).hasSize(2);
        assertThatThrownBy(() -> as(c, c.keeper(), () -> counts.submit(draft.requireId(), null), KEEPER))
                .as("còn dòng chưa đếm")
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_COUNT_INVALID));

        StockCount counted = countAndSubmit(c, draft, line(c.raw(), "845"), line(c.tool(), "12"));
        UUID id = counted.requireId();
        assertThatThrownBy(() -> as(c, c.director(), () -> approve(id, counted), APPROVER))
                .as("cấp một là Kế toán trưởng")
                .satisfies(e -> assertCode(e, DocumentErrorCode.APPROVER_NOT_ELIGIBLE));
        StockCount afterChief = as(c, c.chief(), () -> approve(id, counted), APPROVER);
        assertThat(afterChief.getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertBalance(c, c.raw(), "850", "17000000");

        StockCount posted = as(c, c.director(), () -> approve(id, afterChief), APPROVER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertThat(posted.getDocNo()).isEqualTo("KK-2026-000001");
        assertThat(posted.getShortageTotal()).isEqualByComparingTo("100000");
        assertThat(posted.getSurplusTotal()).isEqualByComparingTo("2000");
        assertBalance(c, c.raw(), "845", "16900000");
        assertBalance(c, c.tool(), "12", "12000");

        drain();
        assertThat(entry(c, "INV-ADJ", id))
                .containsExactlyInAnyOrder(
                        "1381 " + c.org() + " 100000",
                        "152 " + c.org() + " -100000",
                        "153 " + c.org() + " 2000",
                        "3381 " + c.org() + " -2000");
        assertThatThrownBy(() -> as(c, c.keeper(), () -> counts.delete(id, version(posted)), KEEPER))
                .satisfies(e -> assertCode(e, DocumentErrorCode.DOCUMENT_INVALID_STATE));
        assertNoIntegrityIssue(c);
    }

    @Test
    void aCountWithoutAConfiguredFlowCannotBeSubmitted() {
        Company c = company("KF", false);
        postMove(c, opening(c, c.raw(), "10", "1000"));
        StockCount draft = createCount(c);
        StockCount counted = update(c, draft, line(c.raw(), "10"));
        assertThatThrownBy(() -> as(c, c.keeper(), () -> counts.submit(counted.requireId(), null), KEEPER))
                .satisfies(e -> assertCode(e, DocumentErrorCode.APPROVAL_FLOW_MISSING));
    }

    @Test
    void stockMovedAfterTheSnapshotMakesTheCountStaleUntilItIsRecalculated() {
        Company c = company("KS", true);
        postMove(c, opening(c, c.raw(), "10", "1000"));
        StockCount counted = countAndSubmit(c, createCount(c), line(c.raw(), "9"));
        UUID id = counted.requireId();
        StockCount afterChief = as(c, c.chief(), () -> approve(id, counted), APPROVER);

        postMove(c, opening(c, c.raw(), "5", "1000"));
        assertThatThrownBy(() -> as(c, c.director(), () -> approve(id, afterChief), APPROVER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_COUNT_STALE));
        assertBalance(c, c.raw(), "15", "15000");

        StockCount returned = as(
                c, c.director(), () -> counts.returnToDraft(id, version(afterChief), "Tồn đã đổi, đếm lại"), APPROVER);
        StockCount fresh = as(c, c.keeper(), () -> counts.recalculate(id, version(returned)), KEEPER);
        StockCountLine line = fresh.sortedLines().get(0);
        assertThat(line.getSystemQuantity()).isEqualByComparingTo("15");
        assertThat(line.getCountedQuantity()).as("giữ số đếm").isEqualByComparingTo("9");
    }

    @Test
    void fifoShortageTakesTheOldestLayerAndSurplusOpensANewLayerAtTheAverageCost() {
        Company c = company("KI", true);
        long policy = as(c, c.keeper(), () -> policies.current().version(), MASTER);
        as(c, c.keeper(), () -> policies.change(policy, CostingMethod.FIFO), MASTER);
        postMove(c, opening(c, c.raw(), "10", "1000"));
        postMove(c, opening(c, c.raw(), "10", "1500"));

        StockCount shortage = postCount(c, line(c.raw(), "8"));
        // Thiếu 12: 10 × 1.000 + 2 × 1.500 = 13.000; còn 8 × 1.500 = 12.000.
        assertThat(shortage.getShortageTotal()).isEqualByComparingTo("13000");
        assertBalance(c, c.raw(), "8", "12000");

        StockCount surplus = postCount(c, line(c.raw(), "10"));
        assertThat(surplus.getSurplusTotal()).isEqualByComparingTo("3000");
        assertBalance(c, c.raw(), "10", "15000");
        Map<String, Object> layers = inTenant(
                c,
                () -> jdbc.sql("select sum(remaining_quantity) as quantity, sum(remaining_value) as value"
                                + " from inv.cost_layer where item_id = :i")
                        .param("i", c.raw())
                        .query()
                        .singleRow());
        assertThat((BigDecimal) layers.get("quantity")).isEqualByComparingTo("10");
        assertThat((BigDecimal) layers.get("value")).isEqualByComparingTo("15000");
    }

    @Test
    void goodsFoundWithoutAnyStockNeedAUnitCostAndSerialsAreCountedOneByOne() {
        Company c = company("KN", true);
        StockCount draft = createCount(c);
        assertThat(draft.sortedLines()).isEmpty();
        StockCountService.LineInput found =
                new StockCountService.LineInput(c.serialItem(), null, "SN-1", BigDecimal.ONE, null, null);
        StockCount counted = update(c, draft, found);
        assertThatThrownBy(() -> as(c, c.keeper(), () -> counts.submit(counted.requireId(), null), KEEPER))
                .as("hết tồn thì không có giá bình quân")
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_COUNT_INVALID));
        assertThatThrownBy(() -> update(
                        c,
                        counted,
                        new StockCountService.LineInput(c.serialItem(), null, "SN-1", new BigDecimal("2"), null, null)))
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_COUNT_INVALID));

        StockCount submitted = countAndSubmit(
                c,
                counted,
                new StockCountService.LineInput(
                        c.serialItem(), null, "SN-1", BigDecimal.ONE, new BigDecimal("50000"), null));
        StockCount posted = approveAll(c, submitted);
        assertThat(posted.getSurplusTotal()).isEqualByComparingTo("50000");
        assertBalance(c, c.serialItem(), "1", "50000");
    }

    @Test
    void anOpenCountBlocksDeactivatingItsItemAndIsInvisibleToOtherTenantsAndScopes() throws Exception {
        Company c = company("KT", true);
        postMove(c, opening(c, c.raw(), "10", "1000"));
        StockCount emptied = postCount(c, line(c.raw(), "0"));
        assertThat(emptied.getShortageTotal()).isEqualByComparingTo("10000");
        StockCount open = update(
                c,
                createCount(c),
                new StockCountService.LineInput(c.raw(), null, null, BigDecimal.ONE, new BigDecimal("1000"), null));

        Item item = as(c, c.keeper(), () -> items.get(c.raw()), MASTER);
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> items.update(
                                c.raw(),
                                Objects.requireNonNull(item.getVersion()),
                                item.getName(),
                                item.getAccountingGroup(),
                                null,
                                MasterStatus.INACTIVE),
                        MASTER))
                .satisfies(e -> assertCode(e, MasterDataErrorCode.IN_USE));

        Company other = company("KU", false);
        assertThatThrownBy(() -> as(other, other.keeper(), () -> counts.get(open.requireId()), KEEPER))
                .satisfies(e -> assertCode(e, CommonErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> AsTenantUser.callWithScopedGrants(
                        c.tenant(),
                        UUID.randomUUID(),
                        c.expenseOrg(),
                        () -> counts.create(c.warehouse(), DAY, null, List.of()),
                        KEEPER))
                .as("thủ kho của đơn vị khác")
                .satisfies(e -> assertCode(e, CommonErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> counts.create(c.warehouse(), DAY, null, List.of()),
                        "inventory.stock-count:read"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> as(c, c.keeper(), () -> counts.create(c.consignment(), DAY, null, List.of()), KEEPER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_COUNT_INVALID));

        mvc.perform(get("/api/stock-counts/" + emptied.requireId())
                        .with(authentication(
                                TestPrincipals.user(c.tenant(), c.keeper(), "inventory.stock-count:read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].systemQuantity").value("10.0000"))
                .andExpect(jsonPath("$.lines[0].amount").isEmpty())
                .andExpect(jsonPath("$.shortageTotal").isEmpty());
    }

    // ---- hỗ trợ ----

    private Company company(String code, boolean withFlow) {
        UUID tenant = TenantFixtures.newTenant();
        UUID org = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID expenseOrg = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID chief = UUID.randomUUID();
        UUID director = UUID.randomUUID();
        return AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    periods.openYear(2026);
                    UUID uom = uoms.create(code + "-CAI", "Cái", 0).requireId();
                    UUID raw = item(code + "-NVL", ItemType.RAW_MATERIAL, uom, ItemTracking.NONE);
                    UUID tool = item(code + "-CCDC", ItemType.TOOL, uom, ItemTracking.NONE);
                    UUID goods = item(code + "-HH", ItemType.MERCHANDISE, uom, ItemTracking.NONE);
                    UUID serial = item(code + "-SN", ItemType.MERCHANDISE, uom, ItemTracking.SERIAL);
                    UUID warehouse = warehouses
                            .create(code + "-K", "Kho", WarehouseType.STANDARD, org, null)
                            .requireId();
                    UUID consignment = warehouses
                            .create(code + "-KGB", "Kho gửi bán", WarehouseType.CONSIGNMENT, org, null)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    if (withFlow) {
                        flows.create(
                                "STOCK_COUNT",
                                "Kiểm kê",
                                null,
                                null,
                                1,
                                true,
                                List.of(roleOf(chief, "KTT"), roleOf(director, "GD")));
                    }
                    return new Company(
                            tenant,
                            org,
                            expenseOrg,
                            uom,
                            raw,
                            tool,
                            goods,
                            serial,
                            warehouse,
                            consignment,
                            UUID.randomUUID(),
                            chief,
                            director);
                },
                MASTER);
    }

    private UUID roleOf(UUID user, String name) {
        UUID role = access.createRole(name, null, Set.of()).role().requireId();
        access.registerUser(user, "Người duyệt " + name);
        access.assignRole(user, role, null, null);
        return role;
    }

    private UUID item(String code, ItemType type, UUID uom, ItemTracking tracking) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, tracking, false, null)
                .requireId();
    }

    private static StockMoveService.LineInput moveLine(
            Company c, UUID item, String quantity, @Nullable String unitCost, @Nullable OverheadUse use) {
        return new StockMoveService.LineInput(
                null,
                item,
                c.uom(),
                new BigDecimal(quantity),
                unitCost == null ? null : new BigDecimal(unitCost),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                use);
    }

    private static StockMoveService.ManualInput opening(Company c, UUID item, String quantity, String unitCost) {
        return new StockMoveService.ManualInput(
                MoveType.OPENING, DAY, c.warehouse(), null, null, List.of(moveLine(c, item, quantity, unitCost, null)));
    }

    private static StockMoveService.ManualInput overhead(
            Company c, UUID item, String quantity, @Nullable OverheadUse use) {
        return new StockMoveService.ManualInput(
                MoveType.OVERHEAD, DAY, c.warehouse(), null, null, List.of(moveLine(c, item, quantity, null, use)));
    }

    private StockMove postMove(Company c, StockMoveService.ManualInput input) {
        UUID id = as(c, c.keeper(), () -> moves.create(input), KEEPER).requireId();
        as(c, c.keeper(), () -> moves.submit(id, null), KEEPER);
        StockMove posted = as(c, c.chief(), () -> moves.approve(id, 1, null, null), APPROVER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    private void assertInvalidMove(Company c, StockMoveService.ManualInput input) {
        assertThatThrownBy(() -> as(c, c.keeper(), () -> moves.create(input), KEEPER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_MOVE_INVALID));
    }

    private static StockCountService.LineInput line(UUID item, String counted) {
        return new StockCountService.LineInput(item, null, null, new BigDecimal(counted), null, null);
    }

    private StockCount createCount(Company c) {
        return as(c, c.keeper(), () -> counts.create(c.warehouse(), DAY, null, List.of()), KEEPER);
    }

    private StockCount update(Company c, StockCount count, StockCountService.LineInput... lines) {
        return as(
                c,
                c.keeper(),
                () -> counts.update(count.requireId(), version(count), DAY, null, List.of(lines)),
                KEEPER);
    }

    private StockCount countAndSubmit(Company c, StockCount draft, StockCountService.LineInput... lines) {
        StockCount counted = update(c, draft, lines);
        return as(c, c.keeper(), () -> counts.submit(counted.requireId(), null), KEEPER);
    }

    private StockCount approve(UUID id, StockCount seen) {
        return counts.approve(id, version(seen), null, null);
    }

    private StockCount approveAll(Company c, StockCount submitted) {
        UUID id = submitted.requireId();
        StockCount afterChief = as(c, c.chief(), () -> approve(id, submitted), APPROVER);
        StockCount posted = as(c, c.director(), () -> approve(id, afterChief), APPROVER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    private StockCount postCount(Company c, StockCountService.LineInput... lines) {
        return approveAll(c, countAndSubmit(c, createCount(c), lines));
    }

    private static long version(StockCount count) {
        return Objects.requireNonNull(count.getVersion());
    }

    private void drain() {
        while (processor.processBatch() > 0) {
            // xử lý hết sự kiện đang chờ
        }
    }

    /** Các dòng bút toán của sự kiện: "tài khoản đơn-vị số-tiền", Nợ dương, Có âm. */
    private List<String> entry(Company c, String eventCode, UUID document) {
        List<String> lines = new ArrayList<>();
        inTenant(
                        c,
                        () -> jdbc.sql("""
                        select jl.account_code as account, jl.org_unit_id, jl.debit - jl.credit as amount
                        from acc.posting_event pe
                        join acc.journal_line jl on jl.journal_entry_id = pe.journal_entry_id
                        where pe.event_code = :code and pe.document_id = :doc and pe.status = 'POSTED'
                        """)
                                .param("code", eventCode)
                                .param("doc", document)
                                .query()
                                .listOfRows())
                .forEach(row -> lines.add(row.get("account") + " " + row.get("org_unit_id") + " "
                        + ((BigDecimal) row.get("amount")).setScale(0).toPlainString()));
        return lines;
    }

    private List<Map<String, Object>> cards(Company c) {
        return inTenant(
                c, () -> jdbc.sql("select * from acc.deferred_expense").query().listOfRows());
    }

    private void assertBalance(Company c, UUID item, String quantity, String value) {
        Map<String, Object> row = inTenant(
                c,
                () -> jdbc.sql("select quantity, value from inv.stock_balance where item_id = :i and warehouse_id = :w")
                        .param("i", item)
                        .param("w", c.warehouse())
                        .query()
                        .singleRow());
        assertThat((BigDecimal) row.get("quantity")).isEqualByComparingTo(quantity);
        assertThat((BigDecimal) row.get("value")).isEqualByComparingTo(value);
    }

    /** Băm lại chứng từ đã ghi sổ: nội dung phải ổn định qua lần nạp lại (ADR 0044). */
    private void assertNoIntegrityIssue(Company c) {
        integrityJob.run();
        Long issues = inTenant(
                c,
                () -> jdbc.sql("select count(*) from plt.document_integrity_issue")
                        .query(Long.class)
                        .single());
        assertThat(issues).isZero();
    }

    private static void assertCode(Throwable thrown, ErrorCode code) {
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private static <T> T as(Company c, UUID user, Supplier<T> action, String... permissions) {
        return AsTenantUser.callAsUser(c.tenant(), user, action, permissions);
    }

    private static void as(Company c, UUID user, Runnable action, String... permissions) {
        AsTenantUser.callAsUser(
                c.tenant(),
                user,
                () -> {
                    action.run();
                    return true;
                },
                permissions);
    }

    private <T> T inTenant(Company c, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(c.tenant(), () -> tx.execute(status -> action.get())));
    }
}
