package vn.mep.manufacturing.internal.order;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveView;
import vn.mep.manufacturing.events.ProductionStockMoved;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Trả nguyên vật liệu thừa của lệnh về kho (MFG-RET; đảo là MFG-ISS): không vượt số đang ở xưởng, giá trị theo giá xuất bình quân của chính
 * dòng định mức, tính lại lúc ghi sổ; trả hết thì nhận đúng phần giá trị còn lại nên 621 của lệnh về 0.
 */
@Component
class MaterialReturnSource extends OrderStockSource {

    MaterialReturnSource(OrderCounters counters, MasterDataApi masterData, PlatformApi platform) {
        super(
                counters,
                masterData,
                platform,
                MoveType.MATERIAL_RETURN,
                ProductionStockMoved.EVENT_TYPE_RETURN,
                ProductionStockMoved.EVENT_TYPE_ISSUE);
    }

    @Override
    public SourceDraft draft(UUID sourceDocId) {
        OrderCounters.OrderRow order = openOrder(sourceDocId);
        return draftOf(
                order,
                order.materialWarehouseId(),
                materials(sourceDocId, BomLineKind.MATERIAL).stream()
                        .map(line -> draftLine(
                                line.id(),
                                line.itemId(),
                                line.netQuantity(),
                                line.netQuantity().signum() <= 0
                                        ? BigDecimal.ZERO
                                        : Amounts.divide(
                                                line.netAmount(), line.netQuantity(), Amounts.UNIT_PRICE_SCALE)))
                        .toList());
    }

    @Override
    UUID warehouseOf(OrderCounters.OrderRow order) {
        return order.materialWarehouseId();
    }

    @Override
    List<SourceLine> sourceLines(OrderCounters.OrderRow order) {
        return materials(order.id(), BomLineKind.MATERIAL).stream()
                .map(line -> new SourceLine(line.id(), line.itemId()))
                .toList();
    }

    @Override
    void checkQuantities(OrderCounters.OrderRow order, StockMoveView move, CheckPhase phase) {
        Map<UUID, BigDecimal> requested = requested(move);
        List<FieldViolation> violations = new ArrayList<>();
        for (OrderCounters.MaterialRow line : materials(order.id(), BomLineKind.MATERIAL)) {
            BigDecimal quantity = requested.getOrDefault(line.id(), BigDecimal.ZERO);
            if (quantity.compareTo(line.netQuantity()) > 0) {
                violations.add(new FieldViolation(
                        "lines",
                        "Dòng " + line.lineNo() + " của lệnh chỉ còn " + plain(line.netQuantity())
                                + " đã xuất chưa trả, phiếu trả " + plain(quantity) + "."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.RETURN_EXCEEDS_ISSUE, "Số trả vượt số đã xuất cho lệnh.", violations);
        }
    }

    @Override
    public Map<UUID, BigDecimal> receiptAmounts(StockMoveView move) {
        Map<UUID, BigDecimal> quantityLeft = new HashMap<>();
        Map<UUID, BigDecimal> amountLeft = new HashMap<>();
        for (OrderCounters.MaterialRow line : materials(move.sourceDocId(), BomLineKind.MATERIAL)) {
            quantityLeft.put(line.id(), line.netQuantity());
            amountLeft.put(line.id(), line.netAmount());
        }
        Map<UUID, BigDecimal> amounts = new HashMap<>();
        for (StockMoveView.Line line : move.lines()) {
            UUID sourceLineId = Objects.requireNonNull(line.sourceLineId(), "sourceLineId");
            BigDecimal quantity = Objects.requireNonNull(quantityLeft.get(sourceLineId), "quantityLeft");
            BigDecimal value = Objects.requireNonNull(amountLeft.get(sourceLineId), "amountLeft");
            BigDecimal amount = line.baseQuantity().compareTo(quantity) >= 0
                    ? value
                    : Amounts.divide(value.multiply(line.baseQuantity()), quantity, Amounts.VND_SCALE);
            amounts.put(line.lineId(), amount);
            quantityLeft.put(sourceLineId, quantity.subtract(line.baseQuantity()));
            amountLeft.put(sourceLineId, value.subtract(amount));
        }
        return amounts;
    }
}
