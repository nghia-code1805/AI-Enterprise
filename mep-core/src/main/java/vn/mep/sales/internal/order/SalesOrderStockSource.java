package vn.mep.sales.internal.order;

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
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.sales.events.GoodsDelivered;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.delivery.DeliveryLine;
import vn.mep.sales.internal.delivery.DeliveryLineRepository;

/**
 * Nguồn phiếu xuất kho của đơn bán (thiết kế GĐ 2 mục 6.4, cổng {@link StockMoveSource} của {@code inventory}). Chạy trong
 * transaction của phiếu kho.
 * <ul>
 *   <li>{@link #draft}: kho xuất và khách hàng của đơn, phần chưa giao của từng dòng theo đơn vị của dòng; giá do kho tính lúc
 *       ghi sổ.</li>
 *   <li>{@link #check}: khóa đơn {@code FOR UPDATE} (chứng từ nguồn trước tồn kho), đọc lại số đã giao bằng JDBC rồi kiểm đơn
 *       đã duyệt và chưa đóng, cùng kho với đơn, dòng phiếu trỏ dòng đơn cùng mặt hàng, số xuất không vượt phần chưa giao
 *       ({@code DELIVERY_EXCEEDS_ORDER}). Phiếu đảo chỉ kiểm dòng giao chưa có trên hóa đơn bán ({@code DELIVERY_INVOICED}).</li>
 *   <li>{@link #posted}: ghi {@code sal.delivery_line}, cộng số đã giao và trừ phần giữ hàng đã nhả (kho đã nhả giữ hàng của
 *       chính dòng nguồn lúc xuất), phát SAL-DLV: giá vốn hàng từ kho thường theo nhóm, từ kho hàng gửi bán vào 157.</li>
 *   <li>{@link #reversed}: đánh dấu dòng giao đã đảo, trừ số đã giao (phần giữ hàng đã nhả không giữ lại), phát
 *       SAL-DLV-REV.</li>
 * </ul>
 */
@Component
class SalesOrderStockSource implements StockMoveSource {

    private final DeliveryLineRepository deliveryLines;
    private final OrderLineCounters counters;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final JdbcClient jdbc;

    SalesOrderStockSource(
            DeliveryLineRepository deliveryLines,
            OrderLineCounters counters,
            MasterDataApi masterData,
            PlatformApi platform,
            JdbcClient jdbc) {
        this.deliveryLines = deliveryLines;
        this.counters = counters;
        this.masterData = masterData;
        this.platform = platform;
        this.jdbc = jdbc;
    }

    @Override
    public String sourceDocType() {
        return SalesOrder.DOCUMENT_TYPE;
    }

    @Override
    public MoveType moveType() {
        return MoveType.SALES;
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
            lines.add(SourceDraft.Line.ofIssue(
                    line.id(), line.itemId(), line.uomId(), remaining, remainingBase.max(BigDecimal.ZERO)));
        }
        return new SourceDraft(
                order.warehouseId(),
                StockPartnerType.CUSTOMER,
                order.customerId(),
                lines,
                new SourceDraft.Origin(Objects.requireNonNull(order.docNo(), "docNo"), order.orgUnitId()));
    }

    @Override
    public List<PendingSource> pending(Collection<UUID> warehouseIds, int limit) {
        return jdbc.sql("""
                        select o.id, o.doc_no, o.warehouse_id, o.customer_id, o.delivery_date, count(*) as open_lines
                        from sal.sales_order o join sal.sales_order_line l on l.sales_order_id = o.id
                        where o.status = 'APPROVED' and o.closed_at is null and o.warehouse_id in (:warehouses)
                          and l.delivered_quantity < l.base_quantity
                        group by o.id order by o.delivery_date nulls last, o.doc_no limit :limit
                        """)
                .param("warehouses", warehouseIds)
                .param("limit", limit)
                .query((rs, row) -> new PendingSource(
                        rs.getObject("id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("warehouse_id", UUID.class),
                        StockPartnerType.CUSTOMER,
                        rs.getObject("customer_id", UUID.class),
                        rs.getObject("delivery_date", LocalDate.class),
                        rs.getInt("open_lines")))
                .list();
    }

    @Override
    public void check(StockMoveView move, CheckPhase phase) {
        if (move.reversalOfId() != null) {
            order(move.sourceDocId(), true);
            UUID originalId = Objects.requireNonNull(move.reversalOfId(), "reversalOfId");
            for (DeliveryLine line : deliveryLines.lockByStockMove(originalId)) {
                if (line.getInvoicedQuantity().signum() != 0) {
                    throw invoiced();
                }
            }
            return;
        }
        OrderRow order = order(move.sourceDocId(), true);
        requireOpen(order);
        if (!order.warehouseId().equals(move.warehouseId())) {
            throw new BusinessException(
                    SalesErrorCode.REFERENCE_INVALID,
                    "Phiếu xuất không cùng kho xuất với đơn bán.",
                    List.of(new FieldViolation("warehouseId", "Kho xuất phải là kho của đơn bán.")));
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
                        "lines[" + i + "].sourceLineId", "Dòng phiếu không trỏ đúng dòng của đơn bán."));
                continue;
            }
            requested.merge(orderLine.id(), line.baseQuantity(), BigDecimal::add);
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(SalesErrorCode.REFERENCE_INVALID, "Phiếu xuất không khớp đơn bán.", violations);
        }
        for (Map.Entry<UUID, BigDecimal> entry : requested.entrySet()) {
            LineRow orderLine = Objects.requireNonNull(orderLines.get(entry.getKey()), "orderLine");
            if (entry.getValue().compareTo(orderLine.remainingBase()) > 0) {
                violations.add(new FieldViolation(
                        "lines",
                        "Dòng " + orderLine.lineNo() + " của đơn bán chỉ còn "
                                + orderLine.remainingBase().stripTrailingZeros().toPlainString()
                                + " (đơn vị cơ sở) chưa giao, phiếu xuất "
                                + entry.getValue().stripTrailingZeros().toPlainString()
                                + "."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    SalesErrorCode.DELIVERY_EXCEEDS_ORDER, "Số xuất vượt phần chưa giao của đơn bán.", violations);
        }
    }

    @Override
    public void posted(StockMoveView move, List<PostedLine> lines) {
        OrderRow order = order(move.sourceDocId(), true);
        WarehouseInfo warehouse = warehouse(move.warehouseId());
        Map<String, BigDecimal> byGroup = new HashMap<>();
        BigDecimal consignment = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        List<GoodsDelivered.Line> eventLines = new ArrayList<>();
        for (PostedLine posted : lines) {
            UUID orderLineId = Objects.requireNonNull(posted.sourceLineId(), "sourceLineId");
            deliveryLines.save(new DeliveryLine(new DeliveryLine.Content(
                    order.id(),
                    orderLineId,
                    move.id(),
                    posted.lineId(),
                    posted.itemId(),
                    move.warehouseId(),
                    warehouse.orgUnitId(),
                    move.docDate(),
                    posted.baseQuantity(),
                    posted.amount(),
                    posted.consignment())));
            counters.addDelivered(orderLineId, posted.baseQuantity());
            if (posted.consignment()) {
                consignment = consignment.add(posted.amount());
            } else {
                byGroup.merge(posted.accountingGroup().name(), posted.amount(), BigDecimal::add);
            }
            total = total.add(posted.amount());
            eventLines.add(new GoodsDelivered.Line(
                    posted.lineId(), orderLineId, posted.itemId(), posted.baseQuantity(), posted.amount()));
        }
        deliveryLines.flush();
        publish(GoodsDelivered.EVENT_TYPE, move, order, warehouse, byGroup, consignment, total, false, eventLines);
    }

    @Override
    public void reversed(StockMoveView reversal, List<PostedLine> lines) {
        OrderRow order = order(reversal.sourceDocId(), true);
        WarehouseInfo warehouse = warehouse(reversal.warehouseId());
        UUID originalId = Objects.requireNonNull(reversal.reversalOfId(), "reversalOfId");
        for (DeliveryLine line : deliveryLines.lockByStockMove(originalId)) {
            if (line.getInvoicedQuantity().signum() != 0) {
                throw invoiced();
            }
            line.markReversed();
            counters.subtractDelivered(line.getSalesOrderLineId(), line.getBaseQuantity());
        }
        deliveryLines.flush();
        Map<String, BigDecimal> byGroup = new HashMap<>();
        BigDecimal consignment = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        List<GoodsDelivered.Line> eventLines = new ArrayList<>();
        for (PostedLine posted : lines) {
            if (posted.consignment()) {
                consignment = consignment.add(posted.amount());
            } else {
                byGroup.merge(posted.accountingGroup().name(), posted.amount(), BigDecimal::add);
            }
            total = total.add(posted.amount());
            eventLines.add(new GoodsDelivered.Line(
                    posted.lineId(),
                    Objects.requireNonNull(posted.sourceLineId(), "sourceLineId"),
                    posted.itemId(),
                    posted.baseQuantity(),
                    posted.amount()));
        }
        publish(
                GoodsDelivered.EVENT_TYPE_REVERSAL,
                reversal,
                order,
                warehouse,
                byGroup,
                consignment,
                total,
                true,
                eventLines);
    }

    private void publish(
            String eventType,
            StockMoveView move,
            OrderRow order,
            WarehouseInfo warehouse,
            Map<String, BigDecimal> byGroup,
            BigDecimal consignment,
            BigDecimal total,
            boolean reversal,
            List<GoodsDelivered.Line> eventLines) {
        platform.publish(
                eventType,
                SalesOrderService.TOPIC,
                order.id(),
                new GoodsDelivered(
                        move.documentType(),
                        move.id(),
                        move.docNo(),
                        move.docDate(),
                        warehouse.orgUnitId(),
                        order.customerId(),
                        order.id(),
                        move.warehouseId(),
                        GroupAmounts.of(byGroup),
                        Amounts.vnd(consignment),
                        Amounts.vnd(total),
                        reversal,
                        eventLines));
        platform.notifyChange(SalesOrderService.TOPIC, order.id());
    }

    private static BusinessException invoiced() {
        return new BusinessException(
                SalesErrorCode.DELIVERY_INVOICED,
                "Phiếu xuất đã có dòng trên hóa đơn bán; không đảo được. Lập hàng bán bị trả lại thay cho phiếu đảo.");
    }

    private WarehouseInfo warehouse(UUID warehouseId) {
        return masterData
                .warehouse(warehouseId)
                .orElseThrow(() -> new IllegalStateException("Không có kho " + warehouseId + " của phiếu xuất."));
    }

    private static void requireOpen(OrderRow order) {
        if (!"APPROVED".equals(order.status()) || order.closed()) {
            throw new BusinessException(
                    SalesErrorCode.ORDER_NOT_OPEN, "Đơn bán chưa duyệt hoặc đã đóng: không giao thêm hàng.");
        }
    }

    /** Đầu đơn đọc bằng JDBC; {@code lock} thì {@code FOR UPDATE}. */
    private OrderRow order(UUID orderId, boolean lock) {
        return jdbc.sql(
                        "select id, doc_no, org_unit_id, status, closed_at is not null as closed, customer_id, warehouse_id"
                                + " from sal.sales_order where id = :id"
                                + (lock ? " for update" : ""))
                .param("id", orderId)
                .query((rs, row) -> new OrderRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("org_unit_id", UUID.class),
                        rs.getString("status"),
                        rs.getBoolean("closed"),
                        rs.getObject("customer_id", UUID.class),
                        rs.getObject("warehouse_id", UUID.class)))
                .optional()
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy đơn bán " + orderId));
    }

    /** Dòng đơn đọc mới bằng JDBC (số đã giao có thể vừa đổi trong transaction này). */
    private List<LineRow> lines(UUID orderId) {
        return jdbc.sql("""
                        select id, line_no, item_id, uom_id, quantity, base_quantity, delivered_quantity
                        from sal.sales_order_line where sales_order_id = :id order by line_no
                        """)
                .param("id", orderId)
                .query((rs, row) -> new LineRow(
                        rs.getObject("id", UUID.class),
                        rs.getInt("line_no"),
                        rs.getObject("item_id", UUID.class),
                        rs.getObject("uom_id", UUID.class),
                        rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("base_quantity"),
                        rs.getBigDecimal("delivered_quantity")))
                .list();
    }

    private record OrderRow(
            UUID id,
            @Nullable String docNo,
            UUID orgUnitId,
            String status,
            boolean closed,
            UUID customerId,
            UUID warehouseId) {}

    private record LineRow(
            UUID id,
            int lineNo,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            BigDecimal delivered) {

        BigDecimal remainingBase() {
            return baseQuantity.subtract(delivered);
        }
    }
}
