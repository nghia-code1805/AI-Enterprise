package vn.mep.manufacturing.internal.order;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveView;
import vn.mep.manufacturing.events.ProductionStockMoved;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.setting.ProductionSettingService;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Nhập sản phẩm của lệnh theo giá tạm tính (MFG-RCV; đảo là MFG-RCV-REV). Dòng nguồn là chính lệnh. Đã nhập cộng không đạt cộng phiếu này
 * không vượt số đạt của công đoạn cuối (TK-4); lệnh không có quy trình thì không vượt số lượng lệnh cộng mức cho phép. Giá tạm tính lại lúc
 * ghi sổ ({@link ProvisionalCost}).
 */
@Component
class ProductReceiptSource extends OrderStockSource {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final ProductionSettingService settings;
    private final ProvisionalCost provisionalCost;

    ProductReceiptSource(
            OrderCounters counters,
            MasterDataApi masterData,
            PlatformApi platform,
            ProductionSettingService settings,
            ProvisionalCost provisionalCost) {
        super(
                counters,
                masterData,
                platform,
                MoveType.PRODUCTION_RECEIPT,
                ProductionStockMoved.EVENT_TYPE_RECEIPT,
                ProductionStockMoved.EVENT_TYPE_RECEIPT_REVERSAL);
        this.settings = settings;
        this.provisionalCost = provisionalCost;
    }

    @Override
    public SourceDraft draft(UUID sourceDocId) {
        OrderCounters.OrderRow order = openOrder(sourceDocId);
        BigDecimal output = order.routed() ? finishedQuantity(order) : order.quantity();
        // Chưa biết ngày phiếu nên chưa có giá; giá tạm tính lúc ghi sổ (receiptAmounts).
        return draftOf(
                order,
                order.receiptWarehouseId(),
                List.of(draftLine(order.id(), order.itemId(), output.subtract(received(order)), BigDecimal.ZERO)));
    }

    @Override
    UUID warehouseOf(OrderCounters.OrderRow order) {
        return order.receiptWarehouseId();
    }

    @Override
    List<SourceLine> sourceLines(OrderCounters.OrderRow order) {
        return List.of(new SourceLine(order.id(), order.itemId()));
    }

    @Override
    void checkQuantities(OrderCounters.OrderRow order, StockMoveView move, CheckPhase phase) {
        BigDecimal total = received(order);
        for (StockMoveView.Line line : move.lines()) {
            BigDecimal rejected = line.rejectedBaseQuantity();
            total = total.add(line.baseQuantity()).add(rejected == null ? BigDecimal.ZERO : rejected);
        }
        BigDecimal limit = order.routed()
                ? finishedQuantity(order)
                : Amounts.divide(
                        order.quantity().multiply(HUNDRED.add(settings.limits().overProductionPercent())),
                        HUNDRED,
                        Amounts.QUANTITY_SCALE);
        if (total.compareTo(limit) > 0) {
            throw new BusinessException(
                    ManufacturingErrorCode.RECEIPT_EXCEEDS_OUTPUT,
                    order.routed()
                            ? "Số nhập vượt số đạt của công đoạn cuối đã duyệt."
                            : "Số nhập vượt số lượng lệnh cho phép.",
                    List.of(new FieldViolation(
                            "lines",
                            "Tính cả phiếu này lệnh nhập " + plain(total) + ", tối đa " + plain(limit) + ".")));
        }
        if (phase == CheckPhase.SUBMIT) {
            // Báo thiếu giá ngay lúc trình thay vì lúc duyệt cấp cuối.
            provisionalCost.unitCost(order, move.docDate());
        }
    }

    @Override
    public Map<UUID, BigDecimal> receiptAmounts(StockMoveView move) {
        BigDecimal unitCost = provisionalCost.unitCost(counters.order(move.sourceDocId()), move.docDate());
        Map<UUID, BigDecimal> amounts = new HashMap<>();
        for (StockMoveView.Line line : move.lines()) {
            amounts.put(line.lineId(), Amounts.lineAmount(line.baseQuantity(), unitCost));
        }
        return amounts;
    }

    /** Số đạt của công đoạn cuối đã duyệt (phiếu báo công đoạn, {@link OperationOutput}). */
    private BigDecimal finishedQuantity(OrderCounters.OrderRow order) {
        return counters.operations(order.id()).getLast().goodQuantity();
    }

    private static BigDecimal received(OrderCounters.OrderRow order) {
        return order.receivedQuantity().add(order.rejectedQuantity());
    }
}
