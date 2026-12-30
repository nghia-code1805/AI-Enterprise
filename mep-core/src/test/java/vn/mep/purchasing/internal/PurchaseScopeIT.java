package vn.mep.purchasing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.BaseEntity;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.purchasing.internal.creditnote.SupplierCreditNote;
import vn.mep.purchasing.internal.creditnote.SupplierCreditNoteKind;
import vn.mep.purchasing.internal.creditnote.SupplierCreditNoteService;
import vn.mep.purchasing.internal.order.PurchaseOrder;
import vn.mep.purchasing.internal.order.PurchaseOrderService;
import vn.mep.purchasing.internal.order.ReceiptProgress;
import vn.mep.purchasing.internal.requisition.Requisition;
import vn.mep.purchasing.internal.requisition.RequisitionService;
import vn.mep.purchasing.internal.rfq.Rfq;
import vn.mep.purchasing.internal.rfq.RfqService;
import vn.mep.purchasing.internal.supplierinvoice.SupplierInvoice;
import vn.mep.purchasing.internal.supplierinvoice.SupplierInvoiceService;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.CoversDocumentScope;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;

/**
 * Phạm vi đơn vị của chứng từ mua (ADR 0074, giao diện C2 phần 1a): hai chi nhánh A, B dưới một công ty. Người của A không thấy, không
 * mở, không ghi được chứng từ của B; kèm các cách lọc mới của danh sách.
 */
@MepWorkerIntegrationTest
@CoversDocumentScope({"REQUISITION", "PURCHASE_ORDER", "SUPPLIER_INVOICE", "SUPPLIER_CREDIT_NOTE"})
class PurchaseScopeIT {

    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);
    private static final PageRequest PAGE = PageRequest.of(0, 50, Sort.by("id"));
    private static final String[] PURCHASING = {
        "purchasing.requisition:read",
        "purchasing.requisition:create",
        "purchasing.requisition:approve",
        "purchasing.order:read",
        "purchasing.order:create",
        "purchasing.order:approve",
        "purchasing.order:cancel",
        "purchasing.rfq:read",
        "purchasing.rfq:create",
        "purchasing.rfq:update",
        "purchasing.supplier-invoice:read",
        "purchasing.supplier-invoice:create",
        "purchasing.supplier-invoice:approve",
        "purchasing.supplier-credit-note:read",
        "purchasing.supplier-credit-note:create",
        "purchasing.supplier-credit-note:approve",
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:approve"
    };
    private static final RequisitionService.Filter ANY_REQUISITION =
            new RequisitionService.Filter(null, null, null, false);
    private static final PurchaseOrderService.Filter ANY_ORDER =
            new PurchaseOrderService.Filter(null, null, null, null, null, null, false);
    private static final SupplierInvoiceService.Filter ANY_INVOICE =
            new SupplierInvoiceService.Filter(null, null, null, null, null, null);
    private static final SupplierCreditNoteService.Filter ANY_NOTE =
            new SupplierCreditNoteService.Filter(null, null, null, null, null, null);

    @Autowired
    RequisitionService requisitions;

    @Autowired
    PurchaseOrderService orders;

    @Autowired
    RfqService rfqs;

    @Autowired
    SupplierInvoiceService invoices;

    @Autowired
    SupplierCreditNoteService notes;

    @Autowired
    StockMoveService moves;

    @Autowired
    SupplierService suppliers;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    List<ImportTarget> importTargets;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private UUID tenant = UUID.randomUUID();
    private UUID company = UUID.randomUUID();
    private UUID branchA = UUID.randomUUID();
    private UUID branchB = UUID.randomUUID();
    private UUID uom = UUID.randomUUID();
    private UUID goods = UUID.randomUUID();
    private UUID warehouseB = UUID.randomUUID();
    private UUID supplier = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-15T03:00:00Z"));
        tenant = TenantFixtures.newTenant();
        company = UUID.randomUUID();
        branchA = TenantFixtures.newBranch(tenant, company);
        branchB = TenantFixtures.newBranch(tenant, company);
        AsTenantUser.run(
                tenant,
                () -> {
                    periods.openYear(2026);
                    uom = uoms.create("KG", "Ki-lô-gam", 0).requireId();
                    goods = items.create(
                                    "THEP", "Thép tấm", ItemType.MERCHANDISE, null, uom, ItemTracking.NONE, false, null)
                            .requireId();
                    warehouseB = warehouses
                            .create("KB", "Kho chi nhánh B", WarehouseType.STANDARD, branchB, null)
                            .requireId();
                    supplier = suppliers
                            .create("NCC", "Thép Hòa Phát", null, null, 30, null)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                },
                "masterdata.uom:create",
                "masterdata.item:create",
                "masterdata.warehouse:create",
                "masterdata.supplier:create",
                "accounting.period:create");
        AsTenantUser.run(tenant, () -> suppliers.approve(supplier, 0), "masterdata.supplier:approve");
    }

    @Test
    void requisitionsStayInTheirBranchAndTellWhichOrderTheyBecame() {
        Requisition ofA = at(branchA, () -> requisitions.create(request(branchA, "Thép cho xưởng một")));
        Requisition ofB = at(branchB, () -> requisitions.create(request(branchB, "Thép cho xưởng hai")));
        UUID b = ofB.requireId();

        assertThat(requisitionIds(branchA, ANY_REQUISITION)).containsExactly(ofA.requireId());
        assertThat(requisitionIds(company, ANY_REQUISITION)).containsExactlyInAnyOrder(ofA.requireId(), b);
        assertThat(requisitionIds(company, new RequisitionService.Filter("thep hai", null, null, false)))
                .as("tìm không dấu, đủ mọi từ")
                .containsExactly(b);
        missing(() -> at(branchA, () -> requisitions.get(b)));
        missing(() -> at(branchA, () -> requisitions.history(b)));
        forbidden(() -> at(branchA, () -> requisitions.create(request(branchB, "Lập hộ"))));
        forbidden(() -> at(branchA, () -> requisitions.update(b, version(ofB), request(branchB, "Sửa hộ"))));
        forbidden(() -> at(branchA, () -> requisitions.update(ofA.requireId(), version(ofA), request(branchB, "Dời"))));
        forbidden(() -> at(branchA, () -> requisitions.submit(b, null)));
        forbidden(() -> at(branchA, () -> run(() -> requisitions.delete(b, version(ofB)))));

        Requisition pending = at(branchB, () -> requisitions.submit(b, null));
        forbidden(() -> at(branchA, () -> requisitions.approve(b, version(pending), null, null)));
        forbidden(() -> at(branchA, () -> requisitions.returnToDraft(b, version(pending), "Không đúng chỗ")));
        at(company, () -> requisitions.approve(b, version(pending), null, null));

        RequisitionService.Filter waiting = new RequisitionService.Filter(null, null, null, true);
        assertThat(requisitionIds(company, waiting)).containsExactly(b);
        PurchaseOrderService.FromRequisitionInput input =
                new PurchaseOrderService.FromRequisitionInput(b, branchA, DAY, supplier, warehouseB, null);
        forbidden(() -> at(branchA, () -> orders.createFromRequisition(input)));
        PurchaseOrder order = at(company, () -> orders.createFromRequisition(input));
        assertThat(requisitionIds(company, waiting)).isEmpty();
        assertThat(at(branchB, () -> requisitions.get(b)).getPurchaseOrderId()).isEqualTo(order.requireId());
        assertThat(at(company, () -> requisitions.page(DAY, DAY, ANY_REQUISITION, PAGE)).stream()
                        .filter(row -> row.requireId().equals(b))
                        .map(Requisition::getPurchaseOrderId))
                .containsExactly(order.requireId());
        assertThat(ids(at(company, () -> orders.page(DAY, DAY, ofRequisition(b), PAGE))))
                .containsExactly(order.requireId());
    }

    @Test
    void ordersStayInTheirBranchAndShowHowMuchHasArrived() {
        PurchaseOrder ofA = at(branchA, () -> orders.create(order(branchA, "Mua lẻ")));
        PurchaseOrder ofB = at(branchB, () -> orders.create(order(branchB, "Mua thép")));
        UUID b = ofB.requireId();

        assertThat(orderIds(branchA, ANY_ORDER)).containsExactly(ofA.requireId());
        assertThat(orderIds(company, ANY_ORDER)).containsExactlyInAnyOrder(ofA.requireId(), b);
        assertThat(orderIds(branchA, new PurchaseOrderService.Filter(null, null, null, branchB, null, null, false)))
                .as("lọc sang đơn vị ngoài phạm vi thì trống")
                .isEmpty();
        missing(() -> at(branchA, () -> orders.get(b)));
        missing(() -> at(branchA, () -> orders.history(b)));
        forbidden(() -> at(branchA, () -> orders.create(order(branchB, "Lập hộ"))));
        forbidden(() -> at(branchA, () -> orders.update(b, version(ofB), order(branchB, "Sửa hộ"))));
        forbidden(() -> at(branchA, () -> orders.update(ofA.requireId(), version(ofA), order(branchB, "Dời"))));
        forbidden(() -> at(branchA, () -> orders.submit(b, null)));
        forbidden(() -> at(branchA, () -> run(() -> orders.delete(b, version(ofB)))));
        PurchaseOrder pending = at(branchB, () -> orders.submit(b, null));
        forbidden(() -> at(branchA, () -> orders.approve(b, version(pending), null, null)));
        forbidden(() -> at(branchA, () -> orders.returnToDraft(b, version(pending), "Không đúng chỗ")));
        PurchaseOrder approved = at(company, () -> orders.approve(b, version(pending), null, null));
        forbidden(() -> at(branchA, () -> orders.close(b, version(approved), "Nhà cung cấp hết hàng")));

        PurchaseOrderService.Filter waiting = new PurchaseOrderService.Filter(null, null, null, null, null, null, true);
        assertThat(progressOf(b)).isEqualTo(ReceiptProgress.NONE);
        assertThat(orderIds(company, waiting)).as("đơn nháp chưa chờ nhận").containsExactly(b);
        receive(approved, "4");
        assertThat(progressOf(b)).isEqualTo(ReceiptProgress.PARTIAL);
        assertThat(orderIds(company, waiting)).containsExactly(b);
        receive(approved, "6");
        assertThat(progressOf(b)).isEqualTo(ReceiptProgress.FULL);
        assertThat(orderIds(company, waiting)).isEmpty();
    }

    @Test
    void theOpeningOrderFileRejectsRowsOfAnotherBranch() {
        ImportTarget target = importTargets.stream()
                .filter(candidate -> candidate.kind().equals("OPENING_PURCHASE_ORDER"))
                .findFirst()
                .orElseThrow();
        List<ImportRecord> rows =
                List.of(openingRow(2, "DM-1", codeOf(branchA)), openingRow(3, "DM-2", codeOf(branchB)));
        assertThat(issues(branchA, target, rows)).singleElement().satisfies(issue -> {
            assertThat(issue.rowNo()).isEqualTo(3);
            assertThat(issue.column()).isEqualTo("org_unit_code");
        });
        assertThat(issues(company, target, rows)).isEmpty();
    }

    @Test
    void quoteRequestsStayInTheirBranch() {
        Rfq ofB = at(branchB, () -> rfqs.create(quoteRequest("BG-B", branchB))).rfq();
        Rfq ofA = at(branchA, () -> rfqs.create(quoteRequest("BG-A", branchA))).rfq();
        UUID b = ofB.requireId();
        assertThat(ids(at(branchA, () -> rfqs.page(null, null, null, null, PAGE))))
                .containsExactly(ofA.requireId());
        assertThat(ids(at(company, () -> rfqs.page("bg-b", null, null, null, PAGE))))
                .containsExactly(b);
        missing(() -> at(branchA, () -> rfqs.get(b)));
        forbidden(() -> at(branchA, () -> rfqs.create(quoteRequest("BG-C", branchB))));
        forbidden(() -> at(branchA, () -> rfqs.update(b, version(ofB), "Sửa hộ", null, List.of(supplier))));
        forbidden(() -> at(branchA, () -> rfqs.quote(b, version(ofB), supplier, null, List.of())));
        forbidden(() ->
                at(branchA, () -> rfqs.close(b, version(ofB), new RfqService.CloseInput(supplier, DAY, warehouseB))));
        forbidden(() -> at(branchA, () -> rfqs.cancel(b, version(ofB), "Không mua nữa đâu")));
    }

    @Test
    void invoicesCreditNotesAndWhatWaitsForAnInvoiceStayInTheirBranch() {
        PurchaseOrder order = approvedOrder(branchB);
        receive(order, "10");
        UUID received = at(branchB, () -> invoices.receiptLines(supplier, null, null, PAGE)).stream()
                .map(BaseEntity::requireId)
                .findFirst()
                .orElseThrow();

        assertThat(at(branchA, () -> invoices.receiptLines(supplier, null, null, PAGE)))
                .isEmpty();
        assertThat(at(branchA, invoices::awaitingInvoices).items()).isEmpty();
        assertThat(at(branchB, invoices::awaitingInvoices).items())
                .singleElement()
                .satisfies(waiting -> {
                    assertThat(waiting.getSupplierId()).isEqualTo(supplier);
                    assertThat(waiting.getOrgUnitId()).isEqualTo(branchB);
                });

        forbidden(() -> at(branchA, () -> invoices.create(invoice(received))));
        SupplierInvoice draft = at(branchB, () -> invoices.create(invoice(received)));
        UUID id = draft.requireId();
        assertThat(ids(at(branchA, () -> invoices.page(DAY, DAY, ANY_INVOICE, PAGE))))
                .isEmpty();
        assertThat(ids(at(branchB, () -> invoices.page(DAY, DAY, ANY_INVOICE, PAGE))))
                .containsExactly(id);
        assertThat(ids(at(
                        company,
                        () -> invoices.page(
                                DAY,
                                DAY,
                                new SupplierInvoiceService.Filter(
                                        "0000123", null, null, supplier, branchB, order.requireId()),
                                PAGE))))
                .as("tìm theo số hóa đơn của nhà cung cấp, lọc theo đơn mua")
                .containsExactly(id);
        assertThat(ids(at(
                        company,
                        () -> invoices.page(
                                DAY,
                                DAY,
                                new SupplierInvoiceService.Filter(null, null, null, null, null, UUID.randomUUID()),
                                PAGE))))
                .isEmpty();
        missing(() -> at(branchA, () -> invoices.get(id)));
        missing(() -> at(branchA, () -> invoices.history(id)));
        forbidden(() -> at(branchA, () -> invoices.update(id, version(draft), invoice(received))));
        forbidden(() -> at(branchA, () -> invoices.submit(id, null)));
        forbidden(() -> at(branchA, () -> run(() -> invoices.delete(id, version(draft)))));
        SupplierInvoice pending = at(branchB, () -> invoices.submit(id, null));
        forbidden(() -> at(branchA, () -> invoices.approve(id, version(pending), null, null)));
        forbidden(() -> at(branchA, () -> invoices.returnToDraft(id, version(pending), "Không đúng chỗ")));
        at(company, () -> invoices.approve(id, version(pending), null, null));
        processor.processBatch();
        SupplierInvoice posted = at(branchB, () -> invoices.get(id));
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertThat(at(branchB, invoices::awaitingInvoices).items()).isEmpty();
        forbidden(() -> at(branchA, () -> invoices.reverse(id, null, "Nhập sai số hóa đơn")));

        SupplierCreditNoteService.NoteContent content = new SupplierCreditNoteService.NoteContent(
                SupplierCreditNoteKind.ALLOWANCE,
                id,
                DAY,
                null,
                "0000124",
                DAY,
                "Giảm giá thép rỉ",
                List.of(new SupplierCreditNoteService.LineInput(
                        posted.sortedLines().get(0).requireId(), null, new BigDecimal("1000"))));
        forbidden(() -> at(branchA, () -> notes.create(content)));
        SupplierCreditNote note = at(branchB, () -> notes.create(content));
        UUID noteId = note.requireId();
        assertThat(ids(at(branchA, () -> notes.page(DAY, DAY, ANY_NOTE, PAGE)))).isEmpty();
        assertThat(ids(at(
                        company,
                        () -> notes.page(
                                DAY,
                                DAY,
                                new SupplierCreditNoteService.Filter("giam ri", null, supplier, branchB, id, null),
                                PAGE))))
                .containsExactly(noteId);
        missing(() -> at(branchA, () -> notes.get(noteId)));
        missing(() -> at(branchA, () -> notes.history(noteId)));
        forbidden(() -> at(branchA, () -> notes.update(noteId, version(note), content)));
        forbidden(() -> at(branchA, () -> notes.submit(noteId, null)));
        forbidden(() -> at(branchA, () -> run(() -> notes.delete(noteId, version(note)))));
        SupplierCreditNote waiting = at(branchB, () -> notes.submit(noteId, null));
        forbidden(() -> at(branchA, () -> notes.approve(noteId, version(waiting), null, null)));
        forbidden(() -> at(branchA, () -> notes.returnToDraft(noteId, version(waiting), "Không đúng chỗ")));
        at(company, () -> notes.approve(noteId, version(waiting), null, null));
        processor.processBatch();
        forbidden(() -> at(branchA, () -> notes.reverse(noteId, null, "Nhà cung cấp rút lại")));
    }

    // ---- trợ giúp ----

    private RequisitionService.RequisitionContent request(UUID unit, String description) {
        return new RequisitionService.RequisitionContent(
                unit,
                DAY,
                description,
                List.of(new RequisitionService.LineInput(goods, uom, BigDecimal.TEN, DAY.plusDays(3), null)));
    }

    private PurchaseOrderService.OrderContent order(UUID unit, String description) {
        return new PurchaseOrderService.OrderContent(
                unit,
                DAY,
                supplier,
                warehouseB,
                description,
                List.of(new PurchaseOrderService.LineInput(
                        goods, uom, BigDecimal.TEN, new BigDecimal("20000"), null, DAY.plusDays(3))));
    }

    private RfqService.CreateInput quoteRequest(String code, UUID unit) {
        return new RfqService.CreateInput(
                code,
                unit,
                "Hỏi giá thép",
                null,
                null,
                List.of(new RfqService.LineInput(goods, uom, BigDecimal.TEN)),
                List.of(supplier));
    }

    private SupplierInvoiceService.InvoiceContent invoice(UUID receiptLine) {
        return new SupplierInvoiceService.InvoiceContent(
                branchB,
                DAY,
                supplier,
                "C26TAA",
                "0000123",
                DAY,
                "Hóa đơn thép",
                List.of(new SupplierInvoiceService.LineInput(receiptLine, BigDecimal.TEN, new BigDecimal("20000"))));
    }

    private static ImportRecord openingRow(int rowNo, String orderNo, String unitCode) {
        return new ImportRecord(
                rowNo,
                Map.of(
                        "order_no", orderNo,
                        "conversion_date", "2026-06-01",
                        "supplier_code", "NCC",
                        "warehouse_code", "KB",
                        "org_unit_code", unitCode,
                        "item_code", "THEP",
                        "uom_code", "KG",
                        "quantity", "1",
                        "unit_price", "1000"));
    }

    private String codeOf(UUID unit) {
        return at(
                company,
                () -> Objects.requireNonNull(tx.execute(s -> jdbc.sql("select code from md.org_unit where id = :id")
                        .param("id", unit)
                        .query(String.class)
                        .single())));
    }

    private PurchaseOrder approvedOrder(UUID unit) {
        UUID id = at(unit, () -> orders.create(order(unit, "Mua thép"))).requireId();
        PurchaseOrder pending = at(unit, () -> orders.submit(id, null));
        return at(company, () -> orders.approve(id, version(pending), null, null));
    }

    private void receive(PurchaseOrder order, String quantity) {
        UUID line = order.sortedLines().get(0).requireId();
        StockMove draft = at(
                branchB,
                () -> moves.createFromSource(new StockMoveService.SourceInput(
                        PurchaseOrder.DOCUMENT_TYPE,
                        order.requireId(),
                        DAY,
                        null,
                        List.of(new StockMoveService.LineInput(
                                line, null, null, new BigDecimal(quantity), null, null, null, null, null, null)))));
        StockMove pending = at(branchB, () -> moves.submit(draft.requireId(), null));
        at(branchB, () -> moves.approve(draft.requireId(), version(pending), null, null));
    }

    private @Nullable ReceiptProgress progressOf(UUID order) {
        ReceiptProgress listed = at(branchB, () -> orders.page(DAY, DAY, ANY_ORDER, PAGE)).stream()
                .filter(row -> row.requireId().equals(order))
                .findFirst()
                .orElseThrow()
                .getReceiptProgress();
        assertThat(at(branchB, () -> orders.get(order)).getReceiptProgress())
                .as("danh sách và trang chi tiết nói một điều")
                .isEqualTo(listed);
        return listed;
    }

    private Set<UUID> requisitionIds(UUID unit, RequisitionService.Filter filter) {
        return ids(at(unit, () -> requisitions.page(DAY, DAY, filter, PAGE)));
    }

    private Set<UUID> orderIds(UUID unit, PurchaseOrderService.Filter filter) {
        return ids(at(unit, () -> orders.page(DAY, DAY, filter, PAGE)));
    }

    private static PurchaseOrderService.Filter ofRequisition(UUID requisition) {
        return new PurchaseOrderService.Filter(null, null, null, null, null, requisition, false);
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

    /** Người mới, mọi quyền mua hàng giao ở {@code unit}. */
    private <T> T at(UUID unit, Supplier<T> action) {
        return AsTenantUser.callWithScopedGrants(tenant, UUID.randomUUID(), unit, action, PURCHASING);
    }
}
