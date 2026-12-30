package vn.mep.inventory.internal.movement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.inventory.internal.count.StockCount;
import vn.mep.inventory.internal.count.StockCountLine;
import vn.mep.inventory.internal.count.StockCountService;
import vn.mep.inventory.internal.placement.BinTransferService;
import vn.mep.inventory.internal.placement.MoveDraftService;
import vn.mep.inventory.internal.placement.PickingListService;
import vn.mep.inventory.internal.stock.StockBalanceRow;
import vn.mep.inventory.internal.stock.StockQueryService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.partner.CustomerService;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.LocationService;
import vn.mep.masterdata.internal.warehouse.LocationType;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.kernel.BaseEntity;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CursorQuery;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.purchasing.internal.order.PurchaseOrder;
import vn.mep.purchasing.internal.order.PurchaseOrderService;
import vn.mep.sales.internal.order.SalesOrder;
import vn.mep.sales.internal.order.SalesOrderService;
import vn.mep.sales.internal.pricelist.SalesLinePricing;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.CoversDocumentScope;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Phạm vi đơn vị của phiếu kho, kiểm kê, chuyển ô và việc của kho (ADR 0074, giao diện C2 phần 1a). Kho tổng thuộc đơn vị riêng; hai
 * chi nhánh A, B lấy hàng từ đó. Phiếu lập từ đơn: người của chi nhánh có đơn lập và xem được, chỉ người giữ kho xác nhận (TK-259).
 */
@MepWorkerIntegrationTest
@CoversDocumentScope({"STOCK_RECEIPT", "STOCK_ISSUE", "STOCK_TRANSFER", "STOCK_COUNT"})
class StockScopeIT {

    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);
    private static final PageRequest PAGE = PageRequest.of(0, 50, Sort.by("id"));
    private static final StockMoveService.Filter ANY =
            new StockMoveService.Filter(null, null, null, null, null, null, null);
    private static final String[] STOCK = {
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update",
        "inventory.stock-move:approve",
        "inventory.stock-balance:read",
        "inventory.bin-transfer:read",
        "inventory.bin-transfer:create",
        "inventory.stock-count:read",
        "inventory.stock-count:create",
        "inventory.stock-count:approve"
    };
    private static final String[] ORDERS = {
        "sales.order:read",
        "sales.order:create",
        "sales.order:approve",
        "purchasing.order:read",
        "purchasing.order:create",
        "purchasing.order:approve"
    };

    @Autowired
    StockMoveService moves;

    @Autowired
    StockWorkService work;

    @Autowired
    MoveDraftService drafts;

    @Autowired
    StockCountService counts;

    @Autowired
    StockQueryService stock;

    @Autowired
    BinTransferService transfers;

    @Autowired
    PickingListService pickingLists;

    @Autowired
    SalesOrderService salesOrders;

    @Autowired
    PurchaseOrderService purchaseOrders;

    @Autowired
    CustomerService customers;

    @Autowired
    SupplierService suppliers;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    LocationService locations;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    List<ImportTarget> importTargets;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private UUID tenant = UUID.randomUUID();
    private UUID company = UUID.randomUUID();
    private UUID depot = UUID.randomUUID();
    private UUID branchA = UUID.randomUUID();
    private UUID branchB = UUID.randomUUID();
    private UUID uom = UUID.randomUUID();
    private UUID chair = UUID.randomUUID();
    private UUID table = UUID.randomUUID();
    private UUID central = UUID.randomUUID();
    private UUID warehouseA = UUID.randomUUID();
    private UUID warehouseB = UUID.randomUUID();
    private UUID customer = UUID.randomUUID();
    private UUID supplier = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-15T03:00:00Z"));
        tenant = TenantFixtures.newTenant();
        company = UUID.randomUUID();
        depot = TenantFixtures.newBranch(tenant, company);
        branchA = TenantFixtures.newBranch(tenant, company);
        branchB = TenantFixtures.newBranch(tenant, company);
        AsTenantUser.run(
                tenant,
                () -> {
                    periods.openYear(2026);
                    uom = uoms.create("CAI", "Cái", 0).requireId();
                    // Bàn tạo trước ghế: thứ tự theo mã khác thứ tự theo id.
                    table = item("TP-02", "Bàn gỗ");
                    chair = item("TP-01", "Ghế gỗ");
                    central = warehouse("K0", "Kho tổng", depot);
                    warehouseA = warehouse("KA", "Kho chi nhánh A", branchA);
                    warehouseB = warehouse("KB", "Kho chi nhánh B", branchB);
                    customer = customers
                            .create("KH", "Cửa hàng Hoa Sen", null, null, 30)
                            .requireId();
                    supplier = suppliers
                            .create("NCC", "Gỗ An Phát", null, null, 30, null)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                },
                "masterdata.uom:create",
                "masterdata.item:create",
                "masterdata.warehouse:create",
                "masterdata.customer:create",
                "masterdata.supplier:create",
                "accounting.period:create");
        AsTenantUser.run(
                tenant,
                () -> {
                    customers.approve(customer, 0);
                    suppliers.approve(supplier, 0);
                },
                "masterdata.customer:approve",
                "masterdata.supplier:approve");
        inTenant(() -> jdbc.sql("update md.customer set credit_limit = 900000000 where id = :id")
                .param("id", customer)
                .update());
    }

    @Test
    void aBranchPreparesTheIssueFromTheCentralWarehouseAndOnlyItsKeeperConfirms() {
        opening(central, chair, "10");
        SalesOrder order = salesOrder(branchB, central, "4", DAY.plusDays(2));

        forbidden(() -> at(branchA, () -> moves.createFromSource(issueFor(order))));
        StockMove draft = at(branchB, () -> moves.createFromSource(issueFor(order)));
        UUID id = draft.requireId();
        assertThat(draft.getOrgUnitId()).as("phiếu thuộc đơn vị giữ kho").isEqualTo(depot);
        assertThat(draft.getNote()).isEqualTo("Xuất bán theo " + order.getDocNo());
        assertThat(draft.documentParty()).isEqualTo(new DocumentParty(DocumentParty.CUSTOMER, customer));

        assertThat(moveIds(branchB, ANY)).containsExactly(id);
        assertThat(moveIds(branchA, ANY)).isEmpty();
        missing(() -> at(branchA, () -> moves.get(id)));
        missing(() -> at(branchA, () -> moves.history(id)));
        missing(() -> at(branchA, () -> moves.lotChecks(id)));
        forbidden(() -> at(branchA, () -> moves.submit(id, null)));

        StockMove pending = at(branchB, () -> moves.submit(id, null));
        missing(() -> at(branchA, () -> pickingLists.of(List.of(id))));
        assertThat(at(branchB, () -> pickingLists.of(List.of(id))).moves()).hasSize(1);
        forbidden(() -> at(branchB, () -> moves.approve(id, version(pending), null, null)));
        forbidden(() -> at(branchB, () -> moves.returnToDraft(id, version(pending), "Đếm lại")));

        // Thủ kho duy nhất trả về, người lập sửa, chính thủ kho đó xác nhận được (TK-258).
        UUID keeper = UUID.randomUUID();
        StockMove returned = as(keeper, depot, () -> moves.returnToDraft(id, version(pending), "Chỉ còn ba cái đẹp"));
        UUID sourceLine = order.sortedLines().get(0).requireId();
        StockMove edited = at(
                branchB,
                () -> moves.update(
                        id,
                        version(returned),
                        new StockMoveService.UpdateInput(DAY, null, null, " ", List.of(line(sourceLine, "3")))));
        assertThat(edited.getNote()).as("để trống thì lấy lại câu mặc định").isEqualTo(draft.getNote());
        StockMove again = at(branchB, () -> moves.submit(id, null));
        assertThat(as(keeper, depot, () -> moves.approve(id, version(again), null, null))
                        .getStatus())
                .isEqualTo(DocumentStatus.POSTED);

        // Phiếu đảo vẫn thuộc cả hai bên: chi nhánh lập, kho xác nhận.
        forbidden(() -> at(branchA, () -> moves.reverse(id, null, "Khách không nhận hàng")));
        StockMove reversal = at(branchB, () -> moves.reverse(id, null, "Khách không nhận hàng"));
        assertThat(moveIds(branchB, ANY)).containsExactlyInAnyOrder(id, reversal.requireId());
        assertThat(moveIds(branchA, ANY)).isEmpty();
        StockMove reversalPending = at(branchB, () -> moves.submit(reversal.requireId(), null));
        forbidden(() -> at(branchB, () -> moves.approve(reversal.requireId(), version(reversalPending), null, null)));
    }

    @Test
    void aTransferIsSeenAtBothEndsButHandledByTheSendingWarehouse() {
        opening(warehouseA, chair, "10");
        StockMove draft = at(branchA, () -> moves.create(transfer(warehouseA, warehouseB)));
        UUID id = draft.requireId();
        forbidden(() -> at(branchB, () -> moves.create(transfer(warehouseA, warehouseB))));

        assertThat(at(branchB, () -> moves.get(id)).getOrgUnitId()).isEqualTo(branchA);
        assertThat(moveIds(branchB, ANY)).contains(id);
        missing(() -> at(depot, () -> moves.get(id)));
        forbidden(() -> at(
                branchB,
                () -> moves.update(
                        id,
                        version(draft),
                        new StockMoveService.UpdateInput(
                                DAY, warehouseA, warehouseB, null, List.of(manualLine(chair, "1", null))))));
        forbidden(() -> at(branchB, () -> moves.submit(id, null)));
        forbidden(() -> at(branchB, () -> run(() -> moves.delete(id, version(draft)))));

        // Đổi kho đến thì đơn vị xem được đổi theo.
        StockMove moved = at(
                branchA,
                () -> moves.update(
                        id,
                        version(draft),
                        new StockMoveService.UpdateInput(
                                DAY, warehouseA, central, null, List.of(manualLine(chair, "1", null)))));
        missing(() -> at(branchB, () -> moves.get(id)));
        assertThat(at(depot, () -> moves.get(id)).requireId()).isEqualTo(id);
        assertThat(moved.documentSummary()).isEqualTo("Chuyển kho");
        StockMove pending = at(branchA, () -> moves.submit(id, null));
        forbidden(() -> at(depot, () -> moves.approve(id, version(pending), null, null)));
        assertThat(at(branchA, () -> moves.approve(id, version(pending), null, null))
                        .getStatus())
                .isEqualTo(DocumentStatus.POSTED);
    }

    @Test
    void theListIsSearchedAndFilteredByTypeSourcePartnerAndWarehouse() {
        StockMove opening = opening(central, chair, "10");
        SalesOrder order = salesOrder(branchB, central, "4", null);
        UUID issue = at(branchB, () -> moves.createFromSource(issueFor(order))).requireId();
        StockMove incoming = at(branchA, () -> moves.create(openingInput(warehouseA, chair, "5")));

        assertThat(moveIds(company, filter("xuat ban", null, null, null, null))).containsExactly(issue);
        assertThat(moveIds(company, filter(opening.getDocNo(), null, null, null, null)))
                .containsExactly(opening.requireId());
        assertThat(moveIds(company, filter(null, MoveType.SALES, null, null, null)))
                .containsExactly(issue);
        assertThat(moveIds(company, filter(null, null, null, customer, null))).containsExactly(issue);
        assertThat(moveIds(company, filter(null, null, null, null, order.requireId())))
                .containsExactly(issue);
        assertThat(moveIds(company, filter(null, null, warehouseA, null, null))).containsExactly(incoming.requireId());
        assertThat(moveIds(
                        company,
                        new StockMoveService.Filter(
                                null, MoveDirection.RECEIPT, null, DocumentStatus.DRAFT, null, null, null)))
                .containsExactly(incoming.requireId());
        // Nhập mua và xuất cho sản xuất dùng chung giá trị cột ở hai hướng: loại phiếu tự kéo theo hướng.
        assertThat(moveIds(company, filter(null, MoveType.PRODUCTION_RECEIPT, null, null, null)))
                .isEmpty();
    }

    @Test
    void stockWorkListsWhatTheKeeperMustReceiveAndDeliverAndWhoIsAlreadyOnIt() throws Exception {
        opening(central, chair, "10");
        SalesOrder late = salesOrder(branchB, central, "4", DAY);
        SalesOrder noDate = salesOrder(branchA, central, "2", null);
        PurchaseOrder buying = purchaseOrder(branchB, central, DAY.plusDays(5));

        StockWorkService.StockWork all = at(depot, () -> work.of(null, null));
        assertThat(all.more()).isFalse();
        assertThat(all.items())
                .extracting(item -> item.source().docNo())
                .as("hẹn sớm trước, đơn không hẹn ngày sau cùng")
                .containsExactly(late.getDocNo(), buying.getDocNo(), noDate.getDocNo());
        assertThat(at(depot, () -> work.of(MoveDirection.RECEIPT, null)).items())
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.moveType()).isEqualTo(MoveType.PURCHASE);
                    assertThat(item.source().partnerId()).isEqualTo(supplier);
                    assertThat(item.source().dueOn()).isEqualTo(DAY.plusDays(5));
                    assertThat(item.source().openLines()).isEqualTo(1);
                    assertThat(item.unfinished()).isEmpty();
                });
        // Kho của mình mới là việc của mình: chi nhánh B có đơn nhưng kho tổng không phải của B.
        assertThat(at(branchB, () -> work.of(null, null)).items()).isEmpty();
        assertThat(at(branchB, () -> work.of(null, central)).items()).isEmpty();
        assertThat(at(depot, () -> work.of(null, warehouseA)).items()).isEmpty();
        assertThat(at(company, () -> work.of(null, central)).items()).hasSize(3);

        // Giao một phần thì đơn còn đó, kèm phiếu đang làm dở; giao hết thì hết.
        UUID sourceLine = late.sortedLines().get(0).requireId();
        deliver(late, line(sourceLine, "3"));
        StockMove rest = at(branchB, () -> moves.createFromSource(issueFor(late)));
        assertThat(workOn(late))
                .satisfies(item -> assertThat(item.unfinished())
                        .extracting(BaseEntity::requireId)
                        .containsExactly(rest.requireId()));
        mvc.perform(get("/api/stock-work?direction=ISSUE&warehouseId=" + central)
                        .with(authentication(
                                TestPrincipals.user(tenant, UUID.randomUUID(), "inventory.stock-move:create"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].sourceDocNo").value(late.getDocNo()))
                .andExpect(jsonPath("$.items[0].moves[0].id")
                        .value(rest.requireId().toString()))
                .andExpect(jsonPath("$.items[0].moves[0].status").value("DRAFT"));
        StockMove pending = at(branchB, () -> moves.submit(rest.requireId(), null));
        at(depot, () -> moves.approve(rest.requireId(), version(pending), null, null));
        assertThat(at(depot, () -> work.of(MoveDirection.ISSUE, null)).items())
                .extracting(item -> item.source().docNo())
                .containsExactly(noDate.getDocNo());
    }

    @Test
    void theSourceDraftHoldsWhatIsLeftTheUsualBinAndTheMovesAlreadyStarted() throws Exception {
        PurchaseOrder buying = purchaseOrder(branchB, central, DAY.plusDays(5));
        UUID sourceLine = buying.sortedLines().get(0).requireId();
        assertThat(sourceDraft(branchB, buying).lines()).singleElement().satisfies(line -> {
            assertThat(line.quantity()).isEqualByComparingTo("10");
            assertThat(line.locationId()).as("mặt hàng chưa có ô quen").isNull();
        });
        forbidden(() -> sourceDraft(branchA, buying));

        // Bàn đang nằm ở ô A-01 của kho tổng: lần nhập sau điền sẵn ô đó.
        UUID bin = AsTenantUser.call(
                tenant,
                () -> {
                    UUID zone = locations
                            .create(central, "A", "Khu A", LocationType.ZONE, null, null)
                            .requireId();
                    return locations
                            .create(central, "A-01", "Ô 1", LocationType.BIN, zone, null)
                            .requireId();
                },
                "masterdata.location:create");
        UUID first = at(
                        branchB,
                        () -> moves.createFromSource(new StockMoveService.SourceInput(
                                PurchaseOrder.DOCUMENT_TYPE,
                                buying.requireId(),
                                DAY,
                                null,
                                List.of(new StockMoveService.LineInput(
                                        sourceLine,
                                        null,
                                        null,
                                        BigDecimal.valueOf(4),
                                        null,
                                        bin,
                                        null,
                                        null,
                                        null,
                                        null)))))
                .requireId();
        assertThat(sourceDraft(depot, buying).remainder().unfinished())
                .extracting(BaseEntity::requireId)
                .containsExactly(first);
        StockMove pending = at(branchB, () -> moves.submit(first, null));
        at(depot, () -> moves.approve(first, version(pending), null, null));

        mvc.perform(get("/api/stock-moves/source-draft?sourceDocType=PURCHASE_ORDER&sourceDocId=" + buying.requireId())
                        .with(authentication(
                                TestPrincipals.user(tenant, UUID.randomUUID(), "inventory.stock-move:create"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceDocNo").value(buying.getDocNo()))
                .andExpect(jsonPath("$.moveType").value("PURCHASE"))
                .andExpect(jsonPath("$.direction").value("RECEIPT"))
                .andExpect(jsonPath("$.lines[0].quantity").value("6.0000"))
                .andExpect(jsonPath("$.lines[0].baseQuantity").value("6.0000"))
                .andExpect(jsonPath("$.lines[0].tracking").value("NONE"))
                .andExpect(jsonPath("$.lines[0].locationId").value(bin.toString()))
                .andExpect(jsonPath("$.unfinished").isEmpty());
        mvc.perform(get("/api/stock-moves/source-draft?sourceDocType=PURCHASE_ORDER&sourceDocId=" + buying.requireId())
                        .with(authentication(
                                TestPrincipals.user(tenant, UUID.randomUUID(), "inventory.stock-move:read"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void aMistypedExpiryDateIsFixedOnTheDraftButNotOnceTheLotIsUsedElsewhere() throws Exception {
        UUID glue = AsTenantUser.call(
                tenant,
                () -> items.create("KEO", "Keo dán", ItemType.MERCHANDISE, null, uom, ItemTracking.LOT, true, null)
                        .requireId(),
                "masterdata.item:create");
        LocalDate wrong = LocalDate.of(2026, 1, 31);
        LocalDate right = LocalDate.of(2027, 1, 31);
        StockMove draft = at(depot, () -> moves.create(lotReceipt(glue, wrong)));
        UUID id = draft.requireId();
        StockMove fixed = at(
                depot,
                () -> moves.update(
                        id,
                        version(draft),
                        new StockMoveService.UpdateInput(
                                DAY, null, null, null, List.of(lotLine(glue, "3", right), lotLine(glue, "2", right)))));
        assertThat(expiryOf(glue)).isEqualTo(right);
        // Hai dòng cùng lô mà khác hạn dùng trong một phiếu: không biết dòng nào đúng.
        refused(
                InventoryErrorCode.STOCK_MOVE_INVALID,
                () -> at(
                        depot,
                        () -> moves.update(
                                id,
                                version(fixed),
                                new StockMoveService.UpdateInput(
                                        DAY,
                                        null,
                                        null,
                                        null,
                                        List.of(lotLine(glue, "3", right), lotLine(glue, "2", wrong))))));

        StockMove pending = at(depot, () -> moves.submit(id, null));
        StockMove posted = at(depot, () -> moves.approve(id, version(pending), null, null));
        refused(InventoryErrorCode.STOCK_MOVE_INVALID, () -> at(depot, () -> moves.create(lotReceipt(glue, wrong))));
        assertThat(expiryOf(glue)).isEqualTo(right);

        var reader = authentication(TestPrincipals.user(
                tenant, UUID.randomUUID(), "inventory.stock-balance:read", "inventory.stock-move:read"));
        mvc.perform(get("/api/stock-location-balances?itemId=" + glue).with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].lotNo").value("L1"))
                .andExpect(jsonPath("$.items[0].expiryDate").value("2027-01-31"))
                .andExpect(jsonPath("$.items[0].baseUomId").value(uom.toString()));
        mvc.perform(get("/api/stock-balances?itemId=" + glue).with(reader))
                .andExpect(jsonPath("$.items[0].baseUomId").value(uom.toString()));
        mvc.perform(get("/api/stock-moves/" + id).with(reader))
                .andExpect(jsonPath("$.lines[0].expiryDate").value("2027-01-31"))
                .andExpect(jsonPath("$.reversedById").isEmpty());
        UUID reversal = at(depot, () -> moves.reverse(posted.requireId(), null, "Nhập nhầm kho"))
                .requireId();
        mvc.perform(get("/api/stock-moves/" + id).with(reader))
                .andExpect(jsonPath("$.reversedById").value(reversal.toString()));
    }

    @Test
    void countsStayInTheirBranchAndTheCounterKeepsTheUnitPriceTyped() throws Exception {
        StockMove first = opening(warehouseA, chair, "10");
        assertThat(first.getStatus()).isEqualTo(DocumentStatus.POSTED);
        opening(warehouseB, chair, "1");
        StockCount ofA = at(branchA, () -> counts.create(warehouseA, DAY, "Kiểm kê giữa tháng", List.of()));
        StockCount ofB = at(branchB, () -> counts.create(warehouseB, DAY, null, List.of()));
        UUID a = ofA.requireId();

        assertThat(ids(at(branchA, () -> counts.page(DAY, DAY, null, null, null, PAGE))))
                .containsExactly(a);
        assertThat(ids(at(company, () -> counts.page(DAY, DAY, null, null, null, PAGE))))
                .containsExactlyInAnyOrder(a, ofB.requireId());
        assertThat(ids(at(company, () -> counts.page(DAY, DAY, "giua thang", null, null, PAGE))))
                .containsExactly(a);
        missing(() -> at(branchB, () -> counts.get(a)));
        missing(() -> at(branchB, () -> counts.history(a)));
        forbidden(() -> at(branchB, () -> counts.create(warehouseA, DAY, null, List.of())));
        forbidden(() -> at(branchB, () -> counts.recalculate(a, version(ofA))));
        forbidden(() -> at(branchB, () -> counts.submit(a, null)));
        forbidden(() -> at(branchB, () -> run(() -> counts.delete(a, version(ofA)))));

        // Thủ kho không xem được giá vốn, nhưng đọc lại được đơn giá tự nhập nên lần lưu sau không làm mất nó.
        StockCount counted = at(
                branchA,
                () -> counts.update(
                        a,
                        version(ofA),
                        DAY,
                        null,
                        List.of(new StockCountService.LineInput(
                                chair, null, null, new BigDecimal("12"), new BigDecimal("15000"), null))));
        StockCountLine kept = counted.sortedLines().get(0);
        assertThat(kept.getUnitCost()).isEqualByComparingTo("15000");
        var counter = authentication(TestPrincipals.user(
                tenant, UUID.randomUUID(), "inventory.stock-count:read", "inventory.stock-count:create"));
        mvc.perform(get("/api/stock-counts/" + a).with(counter))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].unitCost").value("15000.0000"))
                .andExpect(jsonPath("$.lines[0].baseUomId").value(uom.toString()))
                .andExpect(jsonPath("$.lines[0].amount").isEmpty());
        mvc.perform(get("/api/stock-counts/" + a)
                        .with(authentication(
                                TestPrincipals.user(tenant, UUID.randomUUID(), "inventory.stock-count:read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].unitCost").isEmpty());
    }

    @Test
    void aNewCountFollowsTheWalkThroughTheWarehouse() {
        UUID zone = zone(central, "A");
        UUID second = bin(central, zone, "A-02", 2);
        UUID first = bin(central, zone, "B-01", 1);
        // Bàn (TP-02) nhập trước ghế (TP-01); hàng chưa xếp ô đứng cuối dù mã nhỏ hơn.
        opening(central, chair, "5");
        openingAt(central, table, "3", second);
        openingAt(central, chair, "2", second);
        openingAt(central, table, "1", first);

        StockCount count = at(depot, () -> counts.create(central, DAY, null, List.of()));
        assertThat(count.sortedLines())
                .extracting(StockCountLine::getLineNo, StockCountLine::getLocationId, StockCountLine::getItemId)
                .containsExactly(
                        tuple(1, first, table),
                        tuple(2, second, chair),
                        tuple(3, second, table),
                        tuple(4, null, chair));
    }

    @Test
    void balancesAreOrderedByItemCodeAcrossPagesAndSearchedByCodeAndName() throws Exception {
        opening(central, table, "3");
        opening(warehouseB, chair, "2");
        opening(warehouseA, chair, "1");
        opening(warehouseA, table, "7");

        // TP-01 (KA, KB) rồi TP-02 (K0, KA): xem được mọi kho dù quyền chỉ ở một chi nhánh (TK-260).
        assertThat(quantities(null, 0, 50)).containsExactly("1", "2", "3", "7");
        assertThat(quantities(null, 0, 3)).containsExactly("1", "2", "3");
        assertThat(quantities(null, 1, 3)).as("trang cắt giữa một mặt hàng").containsExactly("7");
        assertThat(quantities(null, 1, 1)).containsExactly("2");
        assertThat(quantities(null, 5, 3)).isEmpty();
        assertThat(quantities("ban go", 0, 50)).containsExactly("3", "7");
        assertThat(quantities("tp-01", 0, 50)).containsExactly("1", "2");
        assertThat(quantities("khong co", 0, 50)).isEmpty();
        var reader = authentication(TestPrincipals.user(tenant, UUID.randomUUID(), "inventory.stock-balance:read"));
        mvc.perform(get("/api/stock-balances?size=3&page=1").with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(4))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].itemId").value(table.toString()));
        mvc.perform(get("/api/stock-location-balances?q=ghe").with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].warehouseId").value(warehouseA.toString()));
    }

    @Test
    void binTransfersAndOpeningStockFollowTheWarehouse() {
        opening(warehouseA, chair, "10");
        UUID shelf = AsTenantUser.call(
                tenant,
                () -> locations
                        .create(warehouseA, "A-01", "Khu một", LocationType.ZONE, null, null)
                        .requireId(),
                "masterdata.location:create");
        List<BinTransferService.LineInput> toShelf =
                List.of(new BinTransferService.LineInput(chair, null, null, shelf, new BigDecimal("4"), null));
        forbidden(() -> at(branchB, () -> transfers.transfer(warehouseA, null, toShelf)));
        at(branchA, () -> transfers.transfer(warehouseA, null, toShelf));
        assertThat(at(branchA, () -> transfers.page(null, null, null, PAGE))).hasSize(1);
        assertThat(at(company, () -> transfers.page(warehouseA, null, null, PAGE)))
                .hasSize(1);
        assertThat(at(branchB, () -> transfers.page(null, null, null, PAGE))).isEmpty();
        assertThat(AsTenantUser.callWithScopedGrants(
                        tenant, UUID.randomUUID(), null, () -> transfers.page(null, null, null, PAGE), STOCK))
                .as("quyền ở cả doanh nghiệp")
                .hasSize(1);
        assertThat(at(branchB, () -> moves.lotDeviations(DAY, DAY, null, CursorQuery.parse(null, null)))
                        .items())
                .isEmpty();

        ImportTarget target = importTargets.stream()
                .filter(candidate -> candidate.kind().equals("OPENING_STOCK"))
                .findFirst()
                .orElseThrow();
        List<ImportRecord> rows = List.of(openingRow(2, "KA"), openingRow(3, "KB"));
        assertThat(issues(branchA, target, rows)).singleElement().satisfies(issue -> {
            assertThat(issue.rowNo()).isEqualTo(3);
            assertThat(issue.column()).isEqualTo("warehouse_code");
        });
    }

    // ---- trợ giúp ----

    private UUID item(String code, String name) {
        return items.create(code, name, ItemType.MERCHANDISE, null, uom, ItemTracking.NONE, false, null)
                .requireId();
    }

    private UUID warehouse(String code, String name, UUID unit) {
        return warehouses.create(code, name, WarehouseType.STANDARD, unit, null).requireId();
    }

    private static ImportRecord openingRow(int rowNo, String warehouse) {
        return new ImportRecord(
                rowNo,
                Map.of(
                        "conversion_date", "2026-06-01",
                        "warehouse_code", warehouse,
                        "item_code", "TP-02",
                        "quantity", "1",
                        "value", "1000"));
    }

    private StockMoveService.ManualInput openingInput(UUID warehouse, UUID item, String quantity) {
        return new StockMoveService.ManualInput(
                MoveType.OPENING, DAY, warehouse, null, null, List.of(manualLine(item, quantity, "10000")));
    }

    /** Phiếu nhập tồn đầu kỳ đã ghi sổ. */
    private StockMove opening(UUID warehouse, UUID item, String quantity) {
        UUID id = at(company, () -> moves.create(openingInput(warehouse, item, quantity)))
                .requireId();
        StockMove pending = at(company, () -> moves.submit(id, null));
        return at(company, () -> moves.approve(id, version(pending), null, null));
    }

    private void openingAt(UUID warehouse, UUID item, String quantity, UUID location) {
        UUID id = at(
                        company,
                        () -> moves.create(new StockMoveService.ManualInput(
                                MoveType.OPENING,
                                DAY,
                                warehouse,
                                null,
                                null,
                                List.of(new StockMoveService.LineInput(
                                        null,
                                        item,
                                        uom,
                                        new BigDecimal(quantity),
                                        new BigDecimal("10000"),
                                        location,
                                        null,
                                        null,
                                        null,
                                        null)))))
                .requireId();
        StockMove pending = at(company, () -> moves.submit(id, null));
        at(company, () -> moves.approve(id, version(pending), null, null));
    }

    private UUID zone(UUID warehouse, String code) {
        return AsTenantUser.call(
                tenant,
                () -> locations
                        .create(warehouse, code, "Khu " + code, LocationType.ZONE, null, null)
                        .requireId(),
                "masterdata.location:create");
    }

    private UUID bin(UUID warehouse, UUID zone, String code, int pickOrder) {
        return AsTenantUser.call(
                tenant,
                () -> locations
                        .create(warehouse, code, "Ô " + code, LocationType.BIN, zone, pickOrder)
                        .requireId(),
                "masterdata.location:create");
    }

    private StockMoveService.ManualInput transfer(UUID from, UUID to) {
        return new StockMoveService.ManualInput(
                MoveType.TRANSFER, DAY, from, to, null, List.of(manualLine(chair, "2", null)));
    }

    private StockMoveService.LineInput manualLine(UUID item, String quantity, @Nullable String unitCost) {
        return new StockMoveService.LineInput(
                null,
                item,
                uom,
                new BigDecimal(quantity),
                unitCost == null ? null : new BigDecimal(unitCost),
                null,
                null,
                null,
                null,
                null);
    }

    private static StockMoveService.LineInput line(UUID sourceLine, String quantity) {
        return new StockMoveService.LineInput(
                sourceLine, null, null, new BigDecimal(quantity), null, null, null, null, null, null);
    }

    private MoveDraftService.MoveDraft sourceDraft(UUID unit, PurchaseOrder order) {
        return at(unit, () -> drafts.of(PurchaseOrder.DOCUMENT_TYPE, order.requireId(), null));
    }

    private StockMoveService.ManualInput lotReceipt(UUID item, LocalDate expiry) {
        return new StockMoveService.ManualInput(
                MoveType.OPENING, DAY, central, null, null, List.of(lotLine(item, "5", expiry)));
    }

    private StockMoveService.LineInput lotLine(UUID item, String quantity, LocalDate expiry) {
        return new StockMoveService.LineInput(
                null, item, uom, new BigDecimal(quantity), BigDecimal.TEN, null, null, "L1", expiry, null);
    }

    private LocalDate expiryOf(UUID item) {
        return inTenant(() -> jdbc.sql("select expiry_date from inv.lot where item_id = :item")
                .param("item", item)
                .query(LocalDate.class)
                .single());
    }

    private static StockMoveService.SourceInput issueFor(SalesOrder order) {
        return new StockMoveService.SourceInput(SalesOrder.DOCUMENT_TYPE, order.requireId(), DAY, null, null);
    }

    private void deliver(SalesOrder order, StockMoveService.LineInput line) {
        UUID id = at(
                        depot,
                        () -> moves.createFromSource(new StockMoveService.SourceInput(
                                SalesOrder.DOCUMENT_TYPE, order.requireId(), DAY, null, List.of(line))))
                .requireId();
        StockMove pending = at(depot, () -> moves.submit(id, null));
        at(depot, () -> moves.approve(id, version(pending), null, null));
    }

    private SalesOrder salesOrder(UUID unit, UUID warehouse, String quantity, @Nullable LocalDate deliveryDate) {
        UUID id = ordering(() -> salesOrders.create(new SalesOrderService.OrderContent(
                        unit,
                        DAY,
                        customer,
                        warehouse,
                        deliveryDate,
                        "Bán ghế",
                        List.of(new SalesLinePricing.LineInput(
                                chair, uom, new BigDecimal(quantity), new BigDecimal("50000"), null)))))
                .requireId();
        SalesOrder pending = ordering(() -> salesOrders.submit(id, null)).order();
        return ordering(() -> salesOrders.approve(id, version(pending), null, null));
    }

    private PurchaseOrder purchaseOrder(UUID unit, UUID warehouse, LocalDate expected) {
        UUID id = ordering(() -> purchaseOrders.create(new PurchaseOrderService.OrderContent(
                        unit,
                        DAY,
                        supplier,
                        warehouse,
                        "Mua bàn",
                        List.of(new PurchaseOrderService.LineInput(
                                table, uom, BigDecimal.TEN, new BigDecimal("20000"), null, expected)))))
                .requireId();
        PurchaseOrder pending = ordering(() -> purchaseOrders.submit(id, null));
        return ordering(() -> purchaseOrders.approve(id, version(pending), null, null));
    }

    private StockWorkService.Work workOn(SalesOrder order) {
        return at(depot, () -> work.of(null, null)).items().stream()
                .filter(item -> item.source().docId().equals(order.requireId()))
                .findFirst()
                .orElseThrow();
    }

    private List<String> quantities(@Nullable String q, int page, int size) {
        return at(branchB, () -> stock.balances(q, null, null, false, new PageQuery(page, size, Sort.unsorted())))
                .map(StockBalanceRow::getQuantity)
                .map(quantity -> quantity.stripTrailingZeros().toPlainString())
                .getContent();
    }

    private static StockMoveService.Filter filter(
            @Nullable String q,
            @Nullable MoveType type,
            @Nullable UUID warehouse,
            @Nullable UUID partner,
            @Nullable UUID source) {
        return new StockMoveService.Filter(q, null, type, null, warehouse, partner, source);
    }

    private Set<UUID> moveIds(UUID unit, StockMoveService.Filter filter) {
        return ids(at(unit, () -> moves.page(DAY, DAY, filter, PAGE)));
    }

    private static void forbidden(ThrowingCallable action) {
        refused(CommonErrorCode.FORBIDDEN, action);
    }

    private static void missing(ThrowingCallable action) {
        refused(CommonErrorCode.NOT_FOUND, action);
    }

    private static void refused(ErrorCode code, ThrowingCallable action) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private List<ImportIssue> issues(UUID unit, ImportTarget target, List<ImportRecord> rows) {
        return at(unit, () -> Objects.requireNonNull(tx.execute(s -> target.validate(rows))));
    }

    private static boolean run(Runnable action) {
        action.run();
        return true;
    }

    private static long version(BaseEntity entity) {
        return Objects.requireNonNull(entity.getVersion());
    }

    private static <E extends BaseEntity> Set<UUID> ids(Page<E> page) {
        return page.stream().map(BaseEntity::requireId).collect(Collectors.toSet());
    }

    private <T> T inTenant(Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(tenant, () -> tx.execute(s -> action.get())));
    }

    private <T> T ordering(Supplier<T> action) {
        return AsTenantUser.callWithScopedGrants(tenant, UUID.randomUUID(), null, action, ORDERS);
    }

    private <T> T as(UUID user, UUID unit, Supplier<T> action) {
        return AsTenantUser.callWithScopedGrants(tenant, user, unit, action, STOCK);
    }

    /** Người mới, mọi quyền kho giao ở {@code unit}. */
    private <T> T at(UUID unit, Supplier<T> action) {
        return as(UUID.randomUUID(), unit, action);
    }
}
