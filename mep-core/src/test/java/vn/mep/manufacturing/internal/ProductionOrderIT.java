package vn.mep.manufacturing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.accounting.internal.reconciliation.InventoryReconciliationService;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.manufacturing.internal.bom.Bom;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.manufacturing.internal.bom.BomService;
import vn.mep.manufacturing.internal.order.ProductionOrder;
import vn.mep.manufacturing.internal.order.ProductionOrderMaterial;
import vn.mep.manufacturing.internal.order.ProductionOrderService;
import vn.mep.manufacturing.internal.planning.PlannedCostService;
import vn.mep.manufacturing.internal.routing.Routing;
import vn.mep.manufacturing.internal.routing.RoutingService;
import vn.mep.manufacturing.internal.workcenter.WorkCenterService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.org.OrgUnitService;
import vn.mep.masterdata.internal.org.OrgUnitType;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.approval.ApprovalFlowService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.iam.AccessService;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Lệnh sản xuất và bốn loại phiếu kho của lệnh (GĐ 3 lát 1, thiết kế GĐ 3 mục 5 và 9.1, ADR 0051) trên PostgreSQL thật, kèm bút toán theo
 * lệnh. Số tính tay lấy từ bộ số liệu cổng: lệnh 100 khung ghế, định mức 1.000 gỗ × 20.000, xuất vượt 40, trả 15 là 300.000.
 */
@MepWorkerIntegrationTest
class ProductionOrderIT {

    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private static final String[] PLANNER = {
        "manufacturing.order:read",
        "manufacturing.order:create",
        "manufacturing.order:cancel",
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update"
    };
    private static final String[] APPROVER = {
        "manufacturing.order:read",
        "manufacturing.order:approve",
        "inventory.stock-move:read",
        "inventory.stock-move:approve"
    };
    private static final String[] SETUP = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.org-unit:create",
        "masterdata.warehouse:create",
        "accounting.period:create",
        "platform.role:create",
        "platform.user:create",
        "platform.user-role:create",
        "platform.approval-flow:create",
        "manufacturing.work-center:create",
        "manufacturing.bom:create",
        "manufacturing.bom:update",
        "manufacturing.routing:create",
        "manufacturing.routing:update",
        "manufacturing.planned-cost:create"
    };

    @Autowired
    ProductionOrderService orders;

    @Autowired
    StockMoveService moves;

    @Autowired
    BomService boms;

    @Autowired
    RoutingService routings;

    @Autowired
    WorkCenterService workCenters;

    @Autowired
    PlannedCostService plannedCosts;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    OrgUnitService orgUnits;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    GeneralLedger ledger;

    @Autowired
    InventoryReconciliationService reconciliation;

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
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    /** {@code frame} là bán thành phẩm có giá kế hoạch, không quy trình; {@code chair} là sản phẩm có quy trình, không giá kế hoạch. */
    private record Plant(
            UUID tenant,
            UUID factory,
            UUID workshop,
            UUID piece,
            UUID wood,
            UUID screw,
            UUID scrap,
            UUID frame,
            UUID chair,
            UUID warehouse,
            UUID planner,
            UUID director,
            UUID keeper) {}

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-15T03:00:00Z"));
    }

    // ---- vòng đời lệnh ----

    @Test
    void anOrderCopiesTheBomReservesMaterialOnApprovalAndReportsShortages() {
        Plant p = plant();
        String body = "{\"orgUnitId\":\"" + p.workshop() + "\",\"docDate\":\"2026-06-15\",\"itemId\":\"" + p.chair()
                + "\",\"quantity\":\"600\",\"materialWarehouseId\":\"" + p.warehouse() + "\",\"receiptWarehouseId\":\""
                + p.warehouse() + "\",\"startDate\":\"2026-06-15\",\"dueDate\":\"2026-06-30\",\"description\":\"Ghế\"}";
        Reply created = call(p, p.planner(), postJson("/api/production-orders", body), PLANNER);
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        assertThat(created.body()
                        .path("materials")
                        .path(0)
                        .path("requiredQuantity")
                        .asString(""))
                .as("4 gỗ mỗi ghế")
                .isEqualTo("2400.0000");
        assertThat(created.body().path("operations").size()).isEqualTo(2);
        String uri = "/api/production-orders/" + created.text("id");

        Reply submitted = call(p, p.planner(), postJson(uri + "/submit", "{}"), PLANNER);
        assertThat(submitted.text("status")).isEqualTo("PENDING_APPROVAL");
        Reply self = call(p, p.planner(), approval(uri, submitted), APPROVER);
        assertThat(self.text("code")).isEqualTo("MEP-PLT-SELF-APPROVAL");
        Reply approved = call(p, p.director(), approval(uri, submitted), APPROVER);
        assertThat(approved.status()).as(approved.body().toString()).isEqualTo(200);
        assertThat(approved.body().path("order").path("docNo").asString("")).isEqualTo("LSX-2026-000001");
        assertThat(approved.body().path("shortages").size()).as("tồn 4.000 gỗ").isZero();
        assertThat(reserved(p, p.wood())).isEqualByComparingTo("2400");

        // Kế toán chọn lệnh cho dòng 621 bằng cách gõ số lệnh (LO-63).
        String found = "/api/production-orders?from=2026-01-01&to=2026-12-31&status=APPROVED&q=";
        assertThat(call(p, p.planner(), get(found + "000001"), PLANNER)
                        .body()
                        .path("totalItems")
                        .asInt())
                .isEqualTo(1);
        assertThat(call(p, p.planner(), get(found + "000009"), PLANNER)
                        .body()
                        .path("totalItems")
                        .asInt())
                .isZero();

        ProductionOrderService.Approved second = approve(p, submit(p, p.chair(), "600", null));
        assertThat(second.shortages()).singleElement().satisfies(line -> {
            assertThat(line.itemId()).isEqualTo(p.wood());
            assertThat(line.required()).isEqualByComparingTo("2400");
            assertThat(line.reserved()).as("4.000 − 2.400 đã giữ").isEqualByComparingTo("1600");
        });

        assertThat(call(
                                p,
                                p.planner(),
                                delete(uri).header("If-Match", Objects.requireNonNull(approved.etag())),
                                PLANNER)
                        .text("code"))
                .isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");
        Plant other = plant();
        assertThat(call(other, other.planner(), get(uri), PLANNER).status())
                .as("doanh nghiệp khác không thấy lệnh")
                .isEqualTo(404);
        assertNoIntegrityIssue(p);
    }

    @Test
    void anOrderNeedsAWorkshopAndAnEffectiveBom() {
        Plant p = plant();
        assertThatThrownBy(() ->
                        as(p, p.planner(), () -> orders.create(content(p, p.factory(), p.frame(), "1", DAY)), PLANNER))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.ORDER_INVALID));
        assertThatThrownBy(() -> as(
                        p,
                        p.planner(),
                        () -> orders.create(content(p, p.workshop(), p.frame(), "1", LocalDate.of(2025, 12, 31))),
                        PLANNER))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.BOM_NOT_FOUND));
    }

    @Test
    void closingReleasesTheReservationNeedsAReasonWhenShortAndStopsEveryMove() {
        Plant p = plant();
        ProductionOrder order = approve(p, submit(p, p.frame(), "100", null)).order();
        StockMove pending = submitMove(p, order, MoveType.PRODUCTION_ISSUE, line(order, p.wood(), "10"));
        assertThatThrownBy(() -> close(p, order, "Ngừng làm mẫu này"))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.ORDER_HAS_OPEN_MOVES));
        StockMove issue = approveMove(p, pending);
        assertThatThrownBy(() -> close(p, order, null)).isInstanceOf(BusinessException.class);

        assertThat(close(p, order, "Ngừng làm mẫu này").getClosedOn()).isEqualTo(DAY);
        assertThat(reserved(p, p.wood())).isZero();
        assertThatThrownBy(() -> submitMove(p, order, MoveType.PRODUCTION_ISSUE, line(order, p.wood(), "1")))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.ORDER_NOT_OPEN));
        assertThatThrownBy(() -> approveMove(p, reversal(p, issue)))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.ORDER_NOT_OPEN));
    }

    // ---- xuất, trả nguyên vật liệu ----

    @Test
    void issuingAboveTheNormGoesToTheDirectorThenTheKeeperAndReturningEverythingClearsAccount621() {
        Plant p = plant();
        ProductionOrder order = approve(p, submit(p, p.frame(), "100", null)).order();
        StockMove issue = postMove(p, order, MoveType.PRODUCTION_ISSUE, line(order, p.wood(), "1000"));
        assertThat(issue.isSourceException()).isFalse();
        assertThat(reserved(p, p.wood())).isZero();
        drain();
        assertThat(entry(p, "MFG-ISS", issue))
                .containsExactlyInAnyOrder(
                        "621 " + p.workshop() + " 20000000 " + order.requireId(),
                        "152 " + p.factory() + " -20000000 null");

        StockMove over = submitMove(p, order, MoveType.PRODUCTION_ISSUE, line(order, p.wood(), "40"));
        assertThat(over.isSourceException()).isTrue();
        assertThatThrownBy(() -> as(p, p.keeper(), () -> approveOnce(over), APPROVER))
                .as("cấp một là Giám đốc")
                .satisfies(e -> assertCode(e, DocumentErrorCode.APPROVER_NOT_ELIGIBLE));
        StockMove afterDirector = as(p, p.director(), () -> approveOnce(over), APPROVER);
        assertThat(afterDirector.getStatus()).isEqualTo(DocumentStatus.PENDING_APPROVAL);
        assertThat(as(p, p.keeper(), () -> approveOnce(afterDirector), APPROVER).getStatus())
                .isEqualTo(DocumentStatus.POSTED);

        StockMove back = postMove(p, order, MoveType.MATERIAL_RETURN, line(order, p.wood(), "15"));
        drain();
        assertThat(entry(p, "MFG-RET", back))
                .as("20.800.000 × 15 / 1.040")
                .containsExactlyInAnyOrder(
                        "152 " + p.factory() + " 300000 null", "621 " + p.workshop() + " -300000 " + order.requireId());
        assertThat(orderBalance(p, "621", order)).isEqualByComparingTo("20500000");

        assertThatThrownBy(() -> submitMove(p, order, MoveType.MATERIAL_RETURN, line(order, p.wood(), "1026")))
                .as("quá số đang ở xưởng ngay lúc lưu phiếu")
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_MOVE_INVALID));
        StockMove late = submitMove(p, order, MoveType.MATERIAL_RETURN, line(order, p.wood(), "10"));
        postMove(p, order, MoveType.MATERIAL_RETURN, line(order, p.wood(), "1025"));
        assertThatThrownBy(() -> approveMove(p, late))
                .as("phiếu khác vừa trả hết trước")
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.RETURN_EXCEEDS_ISSUE));
        drain();
        assertThat(orderBalance(p, "621", order)).isZero();
        assertStock(p, p.wood(), "4000", "80000000");
        assertNoIntegrityIssue(p);
    }

    @Test
    void theLastReturnTakesTheRemainderWhenTheAverageDoesNotDivide() {
        Plant p = plant();
        ProductionOrder order = approve(p, submit(p, p.frame(), "100", null)).order();
        // 3 vít giá trị 1.000 đ: trả 1 là 333, trả nốt 2 phải nhận 667, chia hai dòng phiếu là 334 và 333.
        openingStock(p, p.screw(), "3", "1000");
        ProductionOrder screws =
                approve(p, submit(p, p.frame(), "3", p.screw())).order();
        postMove(p, screws, MoveType.PRODUCTION_ISSUE, line(screws, p.screw(), "3"));
        postMove(p, screws, MoveType.MATERIAL_RETURN, line(screws, p.screw(), "1"));
        assertStock(p, p.screw(), "1", "333");
        postMove(p, screws, MoveType.MATERIAL_RETURN, line(screws, p.screw(), "1"), line(screws, p.screw(), "1"));
        assertStock(p, p.screw(), "3", "1000");
        drain();
        assertThat(orderBalance(p, "621", screws)).isZero();
        assertThat(orderBalance(p, "621", order)).isZero();
    }

    @Test
    void anOrdinaryIssueThatBecomesOverNormWhileWaitingIsRefused() {
        Plant p = plant();
        ProductionOrder order = approve(p, submit(p, p.frame(), "100", null)).order();
        StockMove first = submitMove(p, order, MoveType.PRODUCTION_ISSUE, line(order, p.wood(), "600"));
        StockMove second = submitMove(p, order, MoveType.PRODUCTION_ISSUE, line(order, p.wood(), "600"));
        assertThat(second.isSourceException()).as("lúc trình chưa vượt").isFalse();
        approveMove(p, first);
        assertThatThrownBy(() -> approveMove(p, second))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.ISSUE_EXCEEDS_NORM));
        assertStock(p, p.wood(), "3400", "68000000");
    }

    @Test
    void twoIssuesApprovedAtOnceCannotBothFitTheNorm() {
        Plant p = plant();
        ProductionOrder order = approve(p, submit(p, p.frame(), "100", null)).order();
        Queue<StockMove> waiting = new ConcurrentLinkedQueue<>(List.of(
                submitMove(p, order, MoveType.PRODUCTION_ISSUE, line(order, p.wood(), "600")),
                submitMove(p, order, MoveType.PRODUCTION_ISSUE, line(order, p.wood(), "600"))));
        List<Concurrency.Outcome<StockMove>> outcomes =
                Concurrency.runTogether(2, TIMEOUT, () -> approveMove(p, Objects.requireNonNull(waiting.poll())));
        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(outcome -> !outcome.isSuccess())
                .singleElement()
                .satisfies(outcome ->
                        assertCode(Objects.requireNonNull(outcome.error()), ManufacturingErrorCode.ISSUE_EXCEEDS_NORM));
        assertStock(p, p.wood(), "3400", "68000000");
    }

    @Test
    void anIssueIsReversedOnlyAfterItsReturns() {
        Plant p = plant();
        ProductionOrder order = approve(p, submit(p, p.frame(), "100", null)).order();
        StockMove issue = postMove(p, order, MoveType.PRODUCTION_ISSUE, line(order, p.wood(), "100"));
        StockMove back = postMove(p, order, MoveType.MATERIAL_RETURN, line(order, p.wood(), "10"));
        assertThatThrownBy(() -> approveMove(p, reversal(p, issue)))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.MOVE_NOT_REVERSIBLE));

        StockMove undoneReturn = approveMove(p, reversal(p, back));
        drain();
        assertThat(entry(p, "MFG-ISS", undoneReturn))
                .containsExactlyInAnyOrder(
                        "621 " + p.workshop() + " 200000 " + order.requireId(), "152 " + p.factory() + " -200000 null");
        StockMove undoneIssue = approveMove(p, pendingReversal(p, issue));
        drain();
        assertThat(entry(p, "MFG-RET", undoneIssue))
                .containsExactlyInAnyOrder(
                        "152 " + p.factory() + " 2000000 null",
                        "621 " + p.workshop() + " -2000000 " + order.requireId());
        assertThat(orderBalance(p, "621", order)).isZero();
        assertStock(p, p.wood(), "4000", "80000000");
        assertThat(as(p, p.planner(), () -> orders.progress(order.requireId()), PLANNER)
                        .materials()
                        .values())
                .allSatisfy(line -> {
                    assertThat(line.issued()).isZero();
                    assertThat(line.returned()).isZero();
                });
    }

    // ---- nhập sản phẩm, phế liệu ----

    @Test
    void productsAndScrapCreditTheWorkInProgressOfTheOrderAndTheirReversalsMirrorThem() {
        Plant p = plant();
        ProductionOrder order = approve(p, submit(p, p.frame(), "100", null)).order();
        postMove(p, order, MoveType.PRODUCTION_ISSUE, line(order, p.wood(), "1000"));
        StockMove receipt = postMove(p, order, MoveType.PRODUCTION_RECEIPT, receiptLine(order, "60", "5"));
        StockMove scrap = postMove(p, order, MoveType.PRODUCTION_SCRAP, line(order, p.scrap(), "50"));
        drain();
        assertThat(entry(p, "MFG-RCV", receipt))
                .as("60 × giá kế hoạch 240.000, 5 cái không đạt không vào tồn")
                .containsExactlyInAnyOrder(
                        "154 " + p.factory() + " 14400000 null",
                        "154 " + p.workshop() + " -14400000 " + order.requireId());
        assertThat(entry(p, "MFG-SCR", scrap))
                .containsExactlyInAnyOrder(
                        "152 " + p.factory() + " 500000 null", "154 " + p.workshop() + " -500000 " + order.requireId());
        assertStock(p, p.frame(), "60", "14400000");

        ProductionOrderService.Progress progress =
                as(p, p.planner(), () -> orders.progress(order.requireId()), PLANNER);
        assertThat(progress.received()).isEqualByComparingTo("60");
        assertThat(progress.rejected()).isEqualByComparingTo("5");
        assertThatThrownBy(() -> submitMove(p, order, MoveType.PRODUCTION_RECEIPT, receiptLine(order, "36", null)))
                .as("60 + 5 + 36 > 100")
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.RECEIPT_EXCEEDS_OUTPUT));

        assertThat(reconciliation(p))
                .as("dở dang của lệnh không lẫn vào bán thành phẩm trong kho")
                .isTrue();

        StockMove undoneReceipt = approveMove(p, pendingReversal(p, receipt));
        StockMove undoneScrap = approveMove(p, pendingReversal(p, scrap));
        drain();
        assertThat(entry(p, "MFG-RCV-REV", undoneReceipt))
                .containsExactlyInAnyOrder(
                        "154 " + p.workshop() + " 14400000 " + order.requireId(),
                        "154 " + p.factory() + " -14400000 null");
        assertThat(entry(p, "MFG-SCR-REV", undoneScrap))
                .containsExactlyInAnyOrder(
                        "154 " + p.workshop() + " 500000 " + order.requireId(), "152 " + p.factory() + " -500000 null");
        assertThat(orderBalance(p, "154", order)).isZero();
        assertThat(reconciliation(p)).isTrue();
        assertNoIntegrityIssue(p);
    }

    @Test
    void aRoutedOrderReceivesOnlyWhatTheLastOperationFinishedAtAComputedCost() {
        Plant p = plant();
        ProductionOrder order = approve(p, submit(p, p.chair(), "10", null)).order();
        assertThatThrownBy(() -> submitMove(p, order, MoveType.PRODUCTION_RECEIPT, receiptLine(order, "1", null)))
                .as("chưa báo công đoạn nào")
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.RECEIPT_EXCEEDS_OUTPUT));

        // Đặt thẳng số đạt của công đoạn cuối; đường qua phiếu báo có ở OperationReportIT.
        inTenant(p, () -> jdbc.sql("""
                        update mfg.production_order_operation set good_quantity = 6
                        where production_order_id = :order and op_no = 2
                        """).param("order", order.requireId()).update());
        postMove(p, order, MoveType.PRODUCTION_RECEIPT, receiptLine(order, "6", null));
        // 4 gỗ × 20.000 + khoán 10.000 + 15.000 = 105.000 một ghế.
        assertStock(p, p.chair(), "6", "630000");
    }

    // ---- chiều lệnh trên sổ cái ----

    @Test
    void account621NeedsAnOrderAndOnlyProductionAccountsCarryOne() {
        Plant p = plant();
        ProductionOrder order = approve(p, submit(p, p.frame(), "100", null)).order();
        ProductionOrder draft =
                as(p, p.planner(), () -> orders.create(content(p, p.workshop(), p.frame(), "1", DAY)), PLANNER);
        assertThat(problem(p, "621", null)).isEqualTo(AccountingErrorCode.PRODUCTION_ORDER_INVALID);
        assertThat(problem(p, "6422", order.requireId())).isEqualTo(AccountingErrorCode.PRODUCTION_ORDER_INVALID);
        assertThat(problem(p, "621", UUID.randomUUID())).isEqualTo(AccountingErrorCode.PRODUCTION_ORDER_INVALID);
        assertThat(problem(p, "622", draft.requireId()))
                .as("lệnh chưa duyệt")
                .isEqualTo(AccountingErrorCode.PRODUCTION_ORDER_INVALID);
        assertThat(problem(p, "621", order.requireId())).isNull();
        assertThat(problem(p, "622", order.requireId())).isNull();
        assertThat(problem(p, "622", null))
                .as("622, 627 không bắt buộc có lệnh")
                .isNull();
    }

    private @Nullable ErrorCode problem(Plant p, String account, @Nullable UUID order) {
        return TenantFixtures.asTenant(
                p.tenant(),
                () -> tx.execute(status -> ledger.problemsOf(
                                p.factory(),
                                DAY,
                                List.of(
                                        new LedgerLine(
                                                account,
                                                BigDecimal.TEN,
                                                BigDecimal.ZERO,
                                                null,
                                                null,
                                                null,
                                                p.workshop(),
                                                null,
                                                null,
                                                order),
                                        new LedgerLine("111", BigDecimal.ZERO, BigDecimal.TEN, null, null, null, null)))
                        .map(BusinessException::errorCode)
                        .orElse(null)));
    }

    // ---- dựng dữ liệu ----

    private Plant plant() {
        UUID tenant = TenantFixtures.newTenant();
        UUID root = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID director = UUID.randomUUID();
        UUID keeper = UUID.randomUUID();
        Plant plant = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    periods.openYear(2026);
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    UUID factory = orgUnits.create("NM", "Nhà máy", OrgUnitType.FACTORY, root, null, null, null)
                            .requireId();
                    UUID workshop = orgUnits.create("PX", "Phân xưởng", OrgUnitType.WORKSHOP, factory, null, null, null)
                            .requireId();
                    UUID piece = uoms.create("CAI", "Cái", 0).requireId();
                    UUID wood = item("GO", ItemType.RAW_MATERIAL, piece);
                    UUID screw = item("VIT", ItemType.RAW_MATERIAL, piece);
                    UUID scrap = item("PL", ItemType.RAW_MATERIAL, piece);
                    UUID frame = item("KG", ItemType.SEMI_FINISHED, piece);
                    UUID chair = item("G", ItemType.FINISHED_GOOD, piece);
                    UUID warehouse = warehouses
                            .create("K", "Kho", WarehouseType.STANDARD, factory, null)
                            .requireId();
                    bom(
                            frame,
                            bomLine(BomLineKind.MATERIAL, wood, piece, "10", null),
                            bomLine(BomLineKind.SCRAP, scrap, piece, "0.5", "10000"));
                    bom(chair, bomLine(BomLineKind.MATERIAL, wood, piece, "4", null));
                    UUID center = workCenters.create("MAY", "Máy", workshop).requireId();
                    Routing routing = routings.create(
                            chair,
                            new RoutingService.Content(
                                    LocalDate.of(2026, 1, 1),
                                    List.of(operation("Cắt", center, "10000"), operation("Lắp", center, "15000"))));
                    routings.activate(routing.requireId(), Objects.requireNonNull(routing.getVersion()));
                    plannedCosts.create(frame, LocalDate.of(2026, 1, 1), new BigDecimal("240000"));
                    flows.create(
                            "STOCK_ISSUE_OVER_NORM",
                            "Xuất vượt",
                            null,
                            null,
                            1,
                            true,
                            List.of(roleOf(director, "GD"), roleOf(keeper, "TK")));
                    return new Plant(
                            tenant,
                            factory,
                            workshop,
                            piece,
                            wood,
                            screw,
                            scrap,
                            frame,
                            chair,
                            warehouse,
                            UUID.randomUUID(),
                            director,
                            keeper);
                },
                SETUP);
        openingStock(plant, plant.wood(), "4000", "80000000");
        return plant;
    }

    private UUID item(String code, ItemType type, UUID uom) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, ItemTracking.NONE, false, null)
                .requireId();
    }

    private UUID roleOf(UUID user, String name) {
        UUID role = access.createRole(name, null, Set.of()).role().requireId();
        access.registerUser(user, "Người duyệt " + name);
        access.assignRole(user, role, null, null);
        return role;
    }

    private void bom(UUID item, BomService.LineInput... lines) {
        Bom draft = boms.create(item, new BomService.Content(LocalDate.of(2026, 1, 1), BigDecimal.ONE, List.of(lines)));
        boms.activate(draft.requireId(), Objects.requireNonNull(draft.getVersion()));
    }

    private static BomService.LineInput bomLine(
            BomLineKind kind, UUID item, UUID uom, String quantity, @Nullable String value) {
        return new BomService.LineInput(
                kind, item, uom, new BigDecimal(quantity), null, value == null ? null : new BigDecimal(value));
    }

    private static RoutingService.OperationInput operation(String name, UUID center, String pieceRate) {
        return new RoutingService.OperationInput(name, center, null, null, new BigDecimal(pieceRate));
    }

    /** Tồn đầu kèm bút toán Nợ 152 / Có 41111, để đối chiếu tồn – sổ cái khớp từ đầu. */
    private void openingStock(Plant p, UUID item, String quantity, String amount) {
        StockMoveService.LineInput line = new StockMoveService.LineInput(
                null,
                item,
                p.piece(),
                new BigDecimal(quantity),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                new BigDecimal(amount));
        StockMove draft = as(
                p,
                p.planner(),
                () -> moves.create(new StockMoveService.ManualInput(
                        MoveType.OPENING, DAY, p.warehouse(), null, null, List.of(line))),
                PLANNER);
        approveMove(p, as(p, p.planner(), () -> moves.submit(draft.requireId(), null), PLANNER));
        BigDecimal value = new BigDecimal(amount);
        inTenant(
                p,
                () -> ledger.post(new LedgerPosting(
                        p.factory(),
                        DAY,
                        LedgerSource.MANUAL,
                        "TEST_OPENING",
                        UUID.randomUUID(),
                        null,
                        null,
                        null,
                        "Tồn đầu",
                        List.of(
                                new LedgerLine("152", value, BigDecimal.ZERO, null, null, null, null),
                                new LedgerLine("41111", BigDecimal.ZERO, value, null, null, null, null)))));
    }

    // ---- lệnh ----

    private static ProductionOrderService.OrderContent content(
            Plant p, UUID orgUnit, UUID item, String quantity, LocalDate start) {
        return new ProductionOrderService.OrderContent(
                orgUnit,
                DAY,
                item,
                new BigDecimal(quantity),
                p.warehouse(),
                p.warehouse(),
                start,
                LocalDate.of(2026, 6, 30),
                "Lệnh thử",
                null,
                null);
    }

    /** Lập và trình lệnh; {@code onlyMaterial} khác null thì thay định mức bằng một dòng vật tư đó, một cái mỗi sản phẩm. */
    private ProductionOrder submit(Plant p, UUID item, String quantity, @Nullable UUID onlyMaterial) {
        ProductionOrderService.OrderContent base = content(p, p.workshop(), item, quantity, DAY);
        ProductionOrderService.OrderContent content = onlyMaterial == null
                ? base
                : new ProductionOrderService.OrderContent(
                        base.orgUnitId(),
                        base.docDate(),
                        base.itemId(),
                        base.quantity(),
                        base.materialWarehouseId(),
                        base.receiptWarehouseId(),
                        base.startDate(),
                        base.dueDate(),
                        base.description(),
                        List.of(new ProductionOrderService.MaterialInput(
                                BomLineKind.MATERIAL, onlyMaterial, base.quantity(), null)),
                        null);
        return as(p, p.planner(), () -> orders.submit(orders.create(content).requireId(), null), PLANNER);
    }

    private ProductionOrderService.Approved approve(Plant p, ProductionOrder order) {
        ProductionOrderService.Approved approved = as(
                p,
                p.director(),
                () -> orders.approve(order.requireId(), Objects.requireNonNull(order.getVersion()), null, null),
                APPROVER);
        assertThat(approved.order().getStatus()).isEqualTo(DocumentStatus.APPROVED);
        return approved;
    }

    private ProductionOrder close(Plant p, ProductionOrder order, @Nullable String reason) {
        return as(
                p,
                p.planner(),
                () -> {
                    long version =
                            Objects.requireNonNull(orders.get(order.requireId()).getVersion());
                    return orders.close(order.requireId(), version, DAY, reason);
                },
                PLANNER);
    }

    // ---- phiếu kho ----

    private static StockMoveService.LineInput line(ProductionOrder order, UUID item, String quantity) {
        UUID source = order.sortedMaterials().stream()
                .filter(material -> material.getItemId().equals(item))
                .map(ProductionOrderMaterial::requireId)
                .findFirst()
                .orElseThrow();
        return new StockMoveService.LineInput(
                source, null, null, new BigDecimal(quantity), null, null, null, null, null, null);
    }

    private static StockMoveService.LineInput receiptLine(
            ProductionOrder order, String quantity, @Nullable String rejected) {
        return new StockMoveService.LineInput(
                order.requireId(),
                null,
                null,
                new BigDecimal(quantity),
                null,
                null,
                null,
                null,
                null,
                null,
                rejected == null ? null : new BigDecimal(rejected),
                null,
                null);
    }

    private StockMove submitMove(Plant p, ProductionOrder order, MoveType type, StockMoveService.LineInput... lines) {
        return as(
                p,
                p.planner(),
                () -> {
                    StockMove draft = moves.createFromSource(new StockMoveService.SourceInput(
                            ProductionOrder.DOCUMENT_TYPE, order.requireId(), type, DAY, null, List.of(lines)));
                    return moves.submit(draft.requireId(), null);
                },
                PLANNER);
    }

    private StockMove approveOnce(StockMove move) {
        return moves.approve(move.requireId(), Objects.requireNonNull(move.getVersion()), null, null);
    }

    private StockMove approveMove(Plant p, StockMove move) {
        StockMove posted = as(p, p.director(), () -> approveOnce(move), APPROVER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    private StockMove postMove(Plant p, ProductionOrder order, MoveType type, StockMoveService.LineInput... lines) {
        return approveMove(p, submitMove(p, order, type, lines));
    }

    private StockMove reversal(Plant p, StockMove original) {
        return as(
                p,
                p.planner(),
                () -> moves.submit(
                        moves.reverse(original.requireId(), DAY, "Lập nhầm").requireId(), null),
                PLANNER);
    }

    /** Phiếu đảo đã trình; phiếu đảo có sẵn (lần trước bị từ chối) thì dùng lại, vì mỗi phiếu chỉ có một phiếu đảo. */
    private StockMove pendingReversal(Plant p, StockMove original) {
        List<UUID> existing = inTenant(
                p,
                () -> jdbc.sql("select id from inv.stock_move where reversal_of_id = :id")
                        .param("id", original.requireId())
                        .query(UUID.class)
                        .list());
        return existing.isEmpty()
                ? reversal(p, original)
                : as(
                        p,
                        p.planner(),
                        () -> {
                            StockMove waiting = moves.get(existing.getFirst());
                            return waiting.getStatus() == DocumentStatus.DRAFT
                                    ? moves.submit(waiting.requireId(), null)
                                    : waiting;
                        },
                        PLANNER);
    }

    // ---- đọc kết quả ----

    private void drain() {
        while (processor.processBatch() > 0) {
            // xử lý hết sự kiện đang chờ
        }
    }

    /** Dòng bút toán của sự kiện: "tài khoản đơn-vị số-tiền lệnh", Nợ dương, Có âm. */
    private List<String> entry(Plant p, String eventCode, StockMove move) {
        List<String> lines = new ArrayList<>();
        inTenant(
                        p,
                        () -> jdbc.sql("""
                        select l.account_code as account, l.org_unit_id, l.debit - l.credit as amount, l.production_order_id
                        from acc.posting_event pe
                        join acc.journal_line l on l.journal_entry_id = pe.journal_entry_id
                        where pe.event_code = :code and pe.document_id = :doc and pe.status = 'POSTED'
                        """)
                                .param("code", eventCode)
                                .param("doc", move.requireId())
                                .query()
                                .listOfRows())
                .forEach(row -> lines.add(row.get("account") + " " + row.get("org_unit_id") + " "
                        + ((BigDecimal) row.get("amount")).setScale(0).toPlainString() + " "
                        + row.get("production_order_id")));
        return lines;
    }

    private BigDecimal orderBalance(Plant p, String account, ProductionOrder order) {
        return inTenant(
                p,
                () -> jdbc.sql("""
                        select coalesce(sum(debit - credit), 0) from acc.journal_line
                        where production_order_id = :order and system_code = :account
                        """)
                        .param("order", order.requireId())
                        .param("account", account)
                        .query(BigDecimal.class)
                        .single());
    }

    private BigDecimal reserved(Plant p, UUID item) {
        return inTenant(
                p,
                () -> jdbc.sql(
                                "select coalesce(sum(quantity - released_quantity), 0) from inv.reservation where item_id = :i")
                        .param("i", item)
                        .query(BigDecimal.class)
                        .single());
    }

    private void assertStock(Plant p, UUID item, String quantity, String value) {
        inTenant(p, () -> {
            assertThat(jdbc.sql("select quantity::text || '/' || value::text from inv.stock_balance where item_id = :i")
                            .param("i", item)
                            .query(String.class)
                            .single())
                    .isEqualTo(quantity + ".0000/" + value);
            return true;
        });
    }

    private boolean reconciliation(Plant p) {
        return as(p, p.planner(), () -> reconciliation.at(DAY), "accounting.inventory-reconciliation:read")
                .matched();
    }

    /** Băm lại chứng từ đã ghi sổ: nội dung phải ổn định qua lần nạp lại (ADR 0044). */
    private void assertNoIntegrityIssue(Plant p) {
        integrityJob.run();
        assertThat(inTenant(
                        p,
                        () -> jdbc.sql("select count(*) from plt.document_integrity_issue")
                                .query(Long.class)
                                .single()))
                .isZero();
    }

    private static void assertCode(Throwable thrown, ErrorCode code) {
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private static <T> T as(Plant p, UUID user, Supplier<T> action, String... permissions) {
        return AsTenantUser.callAsUser(p.tenant(), user, action, permissions);
    }

    private <T> T inTenant(Plant p, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(p.tenant(), () -> tx.execute(status -> action.get())));
    }

    private static MockHttpServletRequestBuilder approval(String uri, Reply seen) {
        return postJson(uri + "/approve", "{}").header("If-Match", Objects.requireNonNull(seen.etag()));
    }

    private Reply call(Plant p, UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(p.tenant(), user, permissions))))
                    .andReturn()
                    .getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
