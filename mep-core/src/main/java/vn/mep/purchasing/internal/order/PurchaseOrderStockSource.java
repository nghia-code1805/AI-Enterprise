package vn.mep.purchasing.internal.order;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.PendingSource;
import vn.mep.inventory.PostedLine;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveSource;
import vn.mep.inventory.StockMoveView;
import vn.mep.inventory.StockPartnerType;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.purchasing.events.GoodsReceived;
import vn.mep.purchasing.internal.PurchasingErrorCode;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLineRepository;

/**
 * Nguồn phiếu nhập kho của đơn mua (thiết kế GĐ 2 mục 5.2, cổng {@link StockMoveSource} của {@code inventory}). Chạy trong
 * transaction của phiếu kho.
 * <ul>
 *   <li>{@link #draft}: kho nhận và nhà cung cấp của đơn, phần còn lại của từng dòng theo đơn vị của dòng (số đặt trừ số đã
 *       nhận và số không đạt), đơn giá tạm = thành tiền sau chiết khấu chia số lượng của dòng.</li>
 *   <li>{@link #check}: khóa đơn {@code FOR UPDATE} (thứ tự khóa "chứng từ nguồn trước tồn kho"), đọc lại số đã nhận bằng
 *       JDBC rồi kiểm đơn đã duyệt và chưa đóng, dòng phiếu trỏ dòng đơn cùng mặt hàng, số đạt cộng số không đạt không vượt
 *       phần còn lại ({@code RECEIPT_EXCEEDS_ORDER}); lúc duyệt, người duyệt không phải người lập đơn ({@code SELF_RECEIPT},
 *       M-5). Hai phiếu duyệt đồng thời cùng một dòng xếp hàng ở khóa đơn, người sau thấy số đã cộng của người trước. Phiếu đảo
 *       chỉ kiểm dòng nhập chưa có trên hóa đơn mua ({@code RECEIPT_INVOICED}) và chưa có hàng trả ({@code RECEIPT_IN_USE}).</li>
 *   <li>{@link #posted}: ghi {@code pur.receipt_line}, cộng số đã nhận và số không đạt vào dòng đơn (JDBC, không qua thực thể để
 *       không thành "sửa" đơn đã duyệt), phát PUR-GR.</li>
 *   <li>{@link #reversed}: đánh dấu dòng nhận hàng đã đảo, trừ lại hai số đó, phát PUR-GR-REV.</li>
 * </ul>
 */
@Component
class PurchaseOrderStockSource implements StockMoveSource {

    private final GoodsReceiptLineRepository receiptLines;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final JdbcClient jdbc;

    PurchaseOrderStockSource(
            GoodsReceiptLineRepository receiptLines, MasterDataApi masterData, PlatformApi platform, JdbcClient jdbc) {
        this.receiptLines = receiptLines;
        this.masterData = masterData;
        this.platform = platform;
        this.jdbc = jdbc;
    }

    @Override
    public String sourceDocType() {
        return PurchaseOrder.DOCUMENT_TYPE;
    }

    @Override
    public MoveType moveType() {
        return MoveType.PURCHASE;
    }

    @Override
    public boolean isDefault() {
        return true;
    }

    @Override
    public SourceDraft draft(UUID sourceDocId) {
        OrderRow order = order(sourceDocId, false);
        requireOpen(order);
        List<SourceDraft.Line> lines = new ArrayList<>();
        for (LineRow line : lines(sourceDocId)) {
            BigDecimal remainingBase = line.remainingBase();
            BigDecimal remaining = remainingBase.signum() <= 0
                    ? BigDecimal.ZERO
                    : Amounts.divide(
                            remainingBase.multiply(line.quantity()), line.baseQuantity(), Amounts.QUANTITY_SCALE);
            lines.add(new SourceDraft.Line(
                    line.id(),
                    line.itemId(),
                    line.uomId(),
                    remaining,
                    Amounts.divide(line.amount(), line.quantity(), Amounts.UNIT_PRICE_SCALE)));
        }
        return new SourceDraft(
                order.warehouseId(),
                StockPartnerType.SUPPLIER,
                order.supplierId(),
                lines,
                new SourceDraft.Origin(Objects.requireNonNull(order.docNo(), "docNo"), order.orgUnitId()));
    }

    @Override
    public List<PendingSource> pending(Collection<UUID> warehouseIds, int limit) {
        return jdbc.sql("""
                        select o.id, o.doc_no, o.warehouse_id, o.supplier_id, min(l.expected_date) as due_on, count(*) as open_lines
                        from pur.purchase_order o join pur.purchase_order_line l on l.purchase_order_id = o.id
                        where o.status = 'APPROVED' and o.closed_at is null and o.warehouse_id in (:warehouses)
                          and l.received_quantity + l.rejected_quantity < l.base_quantity
                        group by o.id order by min(l.expected_date) nulls last, o.doc_no limit :limit
                        """)
                .param("warehouses", warehouseIds)
                .param("limit", limit)
                .query((rs, row) -> new PendingSource(
                        rs.getObject("id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("warehouse_id", UUID.class),
                        StockPartnerType.SUPPLIER,
                        rs.getObject("supplier_id", UUID.class),
                        rs.getObject("due_on", LocalDate.class),
                        rs.getInt("open_lines")))
                .list();
    }

    @Override
    public void check(StockMoveView move, CheckPhase phase) {
        if (move.reversalOfId() != null) {
            order(move.sourceDocId(), true);
            UUID originalId = Objects.requireNonNull(move.reversalOfId(), "reversalOfId");
            receiptLines.findByStockMoveId(originalId).forEach(PurchaseOrderStockSource::requireUnused);
            return;
        }
        OrderRow order = order(move.sourceDocId(), true);
        requireOpen(order);
        if (!order.warehouseId().equals(move.warehouseId())) {
            throw new BusinessException(
                    PurchasingErrorCode.REFERENCE_INVALID,
                    "Phiếu nhập không cùng kho nhận với đơn mua.",
                    List.of(new FieldViolation("warehouseId", "Kho nhận phải là kho của đơn mua.")));
        }
        Map<UUID, LineRow> orderLines = new HashMap<>();
        for (LineRow line : lines(move.sourceDocId())) {
            orderLines.put(line.id(), line);
        }
        Map<UUID, BigDecimal> requested = new LinkedHashMap<>();
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < move.lines().size(); i++) {
            StockMoveView.Line line = move.lines().get(i);
            LineRow orderLine = orderLines.get(line.sourceLineId());
            if (orderLine == null || !orderLine.itemId().equals(line.itemId())) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].sourceLineId", "Dòng phiếu không trỏ đúng dòng của đơn mua."));
                continue;
            }
            requested.merge(line.sourceLineId(), line.baseQuantity().add(line.rejectedBaseQuantity()), BigDecimal::add);
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    PurchasingErrorCode.REFERENCE_INVALID, "Phiếu nhập không khớp đơn mua.", violations);
        }
        for (Map.Entry<UUID, BigDecimal> entry : requested.entrySet()) {
            LineRow orderLine = Objects.requireNonNull(orderLines.get(entry.getKey()), "orderLine");
            if (entry.getValue().compareTo(orderLine.remainingBase()) > 0) {
                violations.add(new FieldViolation(
                        "lines",
                        "Dòng " + orderLine.lineNo() + " của đơn mua chỉ còn "
                                + orderLine.remainingBase().stripTrailingZeros().toPlainString()
                                + " (đơn vị cơ sở), phiếu nhận "
                                + entry.getValue().stripTrailingZeros().toPlainString()
                                + "."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    PurchasingErrorCode.RECEIPT_EXCEEDS_ORDER,
                    "Số nhận (đạt cộng không đạt) vượt phần còn lại của đơn mua.",
                    violations);
        }
        if (phase == CheckPhase.APPROVE) {
            UUID approver = CurrentUser.current().map(CurrentUser::userId).orElse(null);
            if (approver != null && approver.equals(order.createdBy())) {
                throw new BusinessException(
                        PurchasingErrorCode.SELF_RECEIPT,
                        "Người lập đơn mua không được xác nhận nhận hàng của chính đơn đó (tách nhiệm, mục 10.3).");
            }
        }
    }

    @Override
    public void posted(StockMoveView move, List<PostedLine> lines) {
        OrderRow order = order(move.sourceDocId(), true);
        WarehouseInfo warehouse = warehouse(move.warehouseId());
        Map<UUID, StockMoveView.Line> viewLines = new HashMap<>();
        for (StockMoveView.Line line : move.lines()) {
            viewLines.put(line.lineId(), line);
        }
        Map<String, BigDecimal> byGroup = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        List<GoodsReceived.Line> eventLines = new ArrayList<>();
        for (PostedLine posted : lines) {
            StockMoveView.Line viewLine = Objects.requireNonNull(viewLines.get(posted.lineId()), "viewLine");
            UUID orderLineId = Objects.requireNonNull(posted.sourceLineId(), "sourceLineId");
            receiptLines.save(new GoodsReceiptLine(new GoodsReceiptLine.Content(
                    order.id(),
                    orderLineId,
                    move.id(),
                    posted.lineId(),
                    posted.itemId(),
                    move.warehouseId(),
                    warehouse.orgUnitId(),
                    move.docDate(),
                    posted.baseQuantity(),
                    viewLine.rejectedBaseQuantity(),
                    posted.amount())));
            addCounters(orderLineId, posted.baseQuantity(), viewLine.rejectedBaseQuantity());
            byGroup.merge(posted.accountingGroup().name(), posted.amount(), BigDecimal::add);
            total = total.add(posted.amount());
            eventLines.add(new GoodsReceived.Line(
                    posted.lineId(), orderLineId, posted.itemId(), posted.baseQuantity(), posted.amount()));
        }
        receiptLines.flush();
        publish(GoodsReceived.EVENT_TYPE, move, order, warehouse, byGroup, total, false, eventLines);
    }

    @Override
    public void reversed(StockMoveView reversal, List<PostedLine> lines) {
        OrderRow order = order(reversal.sourceDocId(), true);
        WarehouseInfo warehouse = warehouse(reversal.warehouseId());
        UUID originalId = Objects.requireNonNull(reversal.reversalOfId(), "reversalOfId");
        for (GoodsReceiptLine line : receiptLines.lockByStockMove(originalId)) {
            requireUnused(line);
            line.markReversed();
            addCounters(
                    line.getPurchaseOrderLineId(),
                    line.getBaseQuantity().negate(),
                    line.getRejectedQuantity().negate());
        }
        receiptLines.flush();
        Map<String, BigDecimal> byGroup = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        List<GoodsReceived.Line> eventLines = new ArrayList<>();
        for (PostedLine posted : lines) {
            byGroup.merge(posted.accountingGroup().name(), posted.amount(), BigDecimal::add);
            total = total.add(posted.amount());
            eventLines.add(new GoodsReceived.Line(
                    posted.lineId(),
                    Objects.requireNonNull(posted.sourceLineId(), "sourceLineId"),
                    posted.itemId(),
                    posted.baseQuantity(),
                    posted.amount()));
        }
        publish(GoodsReceived.EVENT_TYPE_REVERSAL, reversal, order, warehouse, byGroup, total, true, eventLines);
    }

    private void publish(
            String eventType,
            StockMoveView move,
            OrderRow order,
            WarehouseInfo warehouse,
            Map<String, BigDecimal> byGroup,
            BigDecimal total,
            boolean reversal,
            List<GoodsReceived.Line> eventLines) {
        platform.publish(
                eventType,
                PurchaseOrderService.TOPIC,
                order.id(),
                new GoodsReceived(
                        GoodsReceived.DOCUMENT_TYPE,
                        move.id(),
                        move.docNo(),
                        move.docDate(),
                        warehouse.orgUnitId(),
                        order.supplierId(),
                        order.id(),
                        move.warehouseId(),
                        GroupAmounts.of(byGroup),
                        Amounts.vnd(total),
                        reversal,
                        eventLines));
        platform.notifyChange(PurchaseOrderService.TOPIC, order.id());
    }

    /** Cộng (hoặc trừ, khi số âm) số đã nhận và số không đạt của dòng đơn. Người gọi đã khóa đơn. */
    private void addCounters(UUID orderLineId, BigDecimal received, BigDecimal rejected) {
        int updated = jdbc.sql("""
                        update pur.purchase_order_line
                        set received_quantity = received_quantity + :received,
                            rejected_quantity = rejected_quantity + :rejected
                        where id = :id
                        """)
                .param("received", received)
                .param("rejected", rejected)
                .param("id", orderLineId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Không có dòng đơn mua " + orderLineId + " để cộng số đã nhận.");
        }
    }

    private static void requireUnused(GoodsReceiptLine line) {
        if (line.getInvoicedQuantity().signum() != 0) {
            throw new BusinessException(
                    PurchasingErrorCode.RECEIPT_INVOICED,
                    "Phiếu nhập đã có dòng trên hóa đơn mua; đảo hóa đơn trước, hoặc trả hàng cho nhà cung cấp.");
        }
        if (line.getReturnedQuantity().signum() != 0) {
            throw new BusinessException(
                    PurchasingErrorCode.RECEIPT_IN_USE,
                    "Phiếu nhập đã có hàng trả nhà cung cấp; đảo phiếu xuất trả trước.");
        }
        if (line.getLandedCostAmount().signum() != 0) {
            throw new BusinessException(
                    PurchasingErrorCode.RECEIPT_IN_USE,
                    "Phiếu nhập đã được chia chi phí mua hàng; đảo hóa đơn chi phí đó trước.");
        }
    }

    private WarehouseInfo warehouse(UUID warehouseId) {
        return masterData
                .warehouse(warehouseId)
                .orElseThrow(() -> new IllegalStateException("Không có kho " + warehouseId + " của phiếu nhập."));
    }

    private static void requireOpen(OrderRow order) {
        if (!"APPROVED".equals(order.status()) || order.closed()) {
            throw new BusinessException(
                    PurchasingErrorCode.ORDER_NOT_OPEN, "Đơn mua chưa duyệt hoặc đã đóng: không nhận thêm hàng.");
        }
    }

    /** Đầu đơn đọc bằng JDBC; {@code lock} thì {@code FOR UPDATE}. */
    private OrderRow order(UUID orderId, boolean lock) {
        return jdbc.sql(
                        "select id, doc_no, org_unit_id, status, closed_at is not null as closed, supplier_id, warehouse_id, created_by"
                                + " from pur.purchase_order where id = :id"
                                + (lock ? " for update" : ""))
                .param("id", orderId)
                .query((rs, row) -> new OrderRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("org_unit_id", UUID.class),
                        rs.getString("status"),
                        rs.getBoolean("closed"),
                        rs.getObject("supplier_id", UUID.class),
                        rs.getObject("warehouse_id", UUID.class),
                        rs.getObject("created_by", UUID.class)))
                .optional()
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy đơn mua " + orderId));
    }

    /** Dòng đơn đọc mới bằng JDBC (số đã nhận có thể vừa đổi trong transaction này). */
    private List<LineRow> lines(UUID orderId) {
        return jdbc.sql("""
                        select id, line_no, item_id, uom_id, quantity, base_quantity, amount, received_quantity, rejected_quantity
                        from pur.purchase_order_line where purchase_order_id = :id order by line_no
                        """)
                .param("id", orderId)
                .query((rs, row) -> new LineRow(
                        rs.getObject("id", UUID.class),
                        rs.getInt("line_no"),
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("uom_id", UUID.class),
                        rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("base_quantity"),
                        rs.getBigDecimal("amount"),
                        rs.getBigDecimal("received_quantity"),
                        rs.getBigDecimal("rejected_quantity")))
                .list();
    }

    private record OrderRow(
            UUID id,
            @Nullable String docNo,
            UUID orgUnitId,
            String status,
            boolean closed,
            UUID supplierId,
            UUID warehouseId,
            @Nullable UUID createdBy) {}

    private record LineRow(
            UUID id,
            int lineNo,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            BigDecimal amount,
            BigDecimal received,
            BigDecimal rejected) {

        BigDecimal remainingBase() {
            return baseQuantity.subtract(received).subtract(rejected);
        }
    }
}
