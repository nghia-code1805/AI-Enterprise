package vn.mep.manufacturing.internal.order;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.PostedLine;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveSource;
import vn.mep.inventory.StockMoveView;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.manufacturing.events.ProductionStockMoved;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Lớp nền của bốn nguồn phiếu kho lập từ lệnh sản xuất (ADR 0051, thiết kế GĐ 3 mục 5.3), chạy trong transaction của phiếu kho. Mỗi loại
 * phiếu một lớp con trong file này; lớp con nêu kho, dòng nguồn và cách kiểm số lượng.
 * <ul>
 *   <li>{@link #check} khóa đầu lệnh {@code FOR UPDATE} trước khi kho khóa dòng tồn, rồi đọc số theo dõi mới bằng JDBC: hai phiếu cùng
 *       duyệt không cùng lọt giới hạn. Lệnh phải đang mở, kể cả với phiếu đảo.</li>
 *   <li>{@link #posted} ghi {@code mfg.order_stock_line}, cộng số theo dõi, phát sự kiện hạch toán; {@link #reversed} trừ lại và phát mã
 *       đảo.</li>
 * </ul>
 */
abstract class OrderStockSource implements StockMoveSource {

    protected final OrderCounters counters;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final MoveType moveType;
    private final String eventType;
    private final String reversalEventType;

    /** Dòng nguồn: dòng định mức, hoặc chính lệnh với phiếu nhập sản phẩm. */
    protected record SourceLine(UUID id, UUID itemId) {}

    OrderStockSource(
            OrderCounters counters,
            MasterDataApi masterData,
            PlatformApi platform,
            MoveType moveType,
            String eventType,
            String reversalEventType) {
        this.counters = counters;
        this.masterData = masterData;
        this.platform = platform;
        this.moveType = moveType;
        this.eventType = eventType;
        this.reversalEventType = reversalEventType;
    }

    /** Kho của phiếu theo lệnh. */
    abstract UUID warehouseOf(OrderCounters.OrderRow order);

    /** Các dòng phiếu được trỏ tới. */
    abstract List<SourceLine> sourceLines(OrderCounters.OrderRow order);

    /** Kiểm số lượng của phiếu so với số theo dõi của lệnh (lệnh đã khóa). */
    abstract void checkQuantities(OrderCounters.OrderRow order, StockMoveView move, CheckPhase phase);

    /** Kiểm đảo phiếu {@code originalMoveId} (lệnh đã khóa); mặc định luôn được. */
    void checkReversal(OrderCounters.OrderRow order, UUID originalMoveId) {}

    @Override
    public final String sourceDocType() {
        return ProductionOrder.DOCUMENT_TYPE;
    }

    @Override
    public final MoveType moveType() {
        return moveType;
    }

    @Override
    public void check(StockMoveView move, CheckPhase phase) {
        OrderCounters.OrderRow order = counters.lock(move.sourceDocId());
        requireOpen(order);
        UUID originalId = move.reversalOfId();
        if (originalId != null) {
            checkReversal(order, originalId);
            return;
        }
        List<FieldViolation> violations = new ArrayList<>();
        if (!warehouseOf(order).equals(move.warehouseId())) {
            violations.add(new FieldViolation("warehouseId", "Kho phải là kho của lệnh sản xuất cho loại phiếu này."));
        }
        Map<UUID, UUID> itemByLine = new HashMap<>();
        for (SourceLine line : sourceLines(order)) {
            itemByLine.put(line.id(), line.itemId());
        }
        for (int i = 0; i < move.lines().size(); i++) {
            StockMoveView.Line line = move.lines().get(i);
            if (!line.itemId().equals(itemByLine.get(line.sourceLineId()))) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].sourceLineId", "Dòng phiếu không trỏ đúng dòng của lệnh sản xuất."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.STOCK_MOVE_INVALID, "Phiếu kho không khớp lệnh sản xuất.", violations);
        }
        checkQuantities(order, move, phase);
    }

    @Override
    public void posted(StockMoveView move, List<PostedLine> lines) {
        OrderCounters.OrderRow order = counters.lock(move.sourceDocId());
        Map<UUID, BigDecimal> rejected = new HashMap<>();
        for (StockMoveView.Line line : move.lines()) {
            BigDecimal quantity = line.rejectedBaseQuantity();
            rejected.put(line.lineId(), quantity == null ? BigDecimal.ZERO : quantity);
        }
        for (PostedLine line : lines) {
            UUID sourceLineId = Objects.requireNonNull(line.sourceLineId(), "sourceLineId");
            counters.add(
                    order.id(),
                    new OrderCounters.StockLine(
                            moveType == MoveType.PRODUCTION_RECEIPT ? null : sourceLineId,
                            moveType,
                            move.id(),
                            line.lineId(),
                            line.itemId(),
                            move.docDate(),
                            line.baseQuantity(),
                            rejected.getOrDefault(line.lineId(), BigDecimal.ZERO),
                            line.amount()));
        }
        publish(eventType, order, move, lines, false);
    }

    @Override
    public void reversed(StockMoveView reversal, List<PostedLine> lines) {
        OrderCounters.OrderRow order = counters.lock(reversal.sourceDocId());
        counters.reverse(
                order.id(), Objects.requireNonNull(reversal.reversalOfId(), "reversalOfId"), reversal.docDate());
        publish(reversalEventType, order, reversal, lines, true);
    }

    /** Lệnh đang mở, đọc không khóa, cho {@link #draft}. */
    protected final OrderCounters.OrderRow openOrder(UUID orderId) {
        OrderCounters.OrderRow order = counters.order(orderId);
        requireOpen(order);
        return order;
    }

    protected final UUID baseUom(UUID itemId) {
        return masterData
                .item(itemId)
                .orElseThrow(() -> new IllegalStateException("Không có mặt hàng " + itemId + " của lệnh sản xuất."))
                .baseUomId();
    }

    /** Dòng định mức thuộc {@code kind}, theo thứ tự dòng. */
    protected final List<OrderCounters.MaterialRow> materials(UUID orderId, BomLineKind kind) {
        return counters.materials(orderId).stream()
                .filter(line -> line.kind() == kind)
                .toList();
    }

    /** Tổng số lượng của phiếu theo dòng nguồn (một dòng nguồn có thể nằm trên nhiều dòng phiếu, mỗi lô một dòng). */
    protected static Map<UUID, BigDecimal> requested(StockMoveView move) {
        Map<UUID, BigDecimal> bySource = new LinkedHashMap<>();
        for (StockMoveView.Line line : move.lines()) {
            bySource.merge(
                    Objects.requireNonNull(line.sourceLineId(), "sourceLineId"), line.baseQuantity(), BigDecimal::add);
        }
        return bySource;
    }

    protected static String plain(BigDecimal quantity) {
        return quantity.stripTrailingZeros().toPlainString();
    }

    private static void requireOpen(OrderCounters.OrderRow order) {
        if (!"APPROVED".equals(order.status()) || order.closed()) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_NOT_OPEN,
                    "Lệnh sản xuất chưa duyệt hoặc đã đóng: không lập, duyệt hay đảo phiếu kho của lệnh được.");
        }
    }

    private void publish(
            String type, OrderCounters.OrderRow order, StockMoveView move, List<PostedLine> lines, boolean reversal) {
        WarehouseInfo warehouse = masterData
                .warehouse(move.warehouseId())
                .orElseThrow(() -> new IllegalStateException("Không có kho " + move.warehouseId()));
        Map<String, BigDecimal> byGroup = new HashMap<>();
        List<ProductionStockMoved.Line> eventLines = new ArrayList<>();
        for (PostedLine line : lines) {
            byGroup.merge(line.accountingGroup().name(), line.amount(), BigDecimal::add);
            eventLines.add(new ProductionStockMoved.Line(
                    line.lineId(),
                    Objects.requireNonNull(line.sourceLineId(), "sourceLineId"),
                    line.itemId(),
                    line.baseQuantity(),
                    line.amount()));
        }
        GroupAmounts amounts = GroupAmounts.of(byGroup);
        platform.publish(
                type,
                ProductionOrderService.TOPIC,
                order.id(),
                new ProductionStockMoved(
                        move.documentType(),
                        move.id(),
                        move.docNo(),
                        move.docDate(),
                        warehouse.orgUnitId(),
                        order.id(),
                        order.orgUnitId(),
                        warehouse.id(),
                        amounts,
                        amounts.total(),
                        reversal,
                        eventLines));
        platform.notifyChange(ProductionOrderService.TOPIC, order.id());
    }

    /** Gợi ý phiếu kho của lệnh: không có đối tác. */
    protected static SourceDraft draftOf(OrderCounters.OrderRow order, UUID warehouseId, List<SourceDraft.Line> lines) {
        return new SourceDraft(
                warehouseId,
                null,
                null,
                lines,
                new SourceDraft.Origin(Objects.requireNonNull(order.docNo(), "docNo"), order.orgUnitId()));
    }

    /** Một dòng gợi ý; số còn lại âm (đã vượt) coi là 0. */
    protected final SourceDraft.Line draftLine(
            UUID sourceLineId, UUID itemId, BigDecimal remaining, @Nullable BigDecimal unitCost) {
        return new SourceDraft.Line(
                sourceLineId, itemId, baseUom(itemId), Amounts.quantity(remaining.max(BigDecimal.ZERO)), unitCost);
    }
}
