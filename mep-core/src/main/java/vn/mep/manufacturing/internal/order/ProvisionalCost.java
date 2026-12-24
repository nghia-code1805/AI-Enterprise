package vn.mep.manufacturing.internal.order;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.InventoryApi;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.manufacturing.internal.planning.PlannedCost;
import vn.mep.manufacturing.internal.planning.PlannedCostService;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;

/**
 * Giá tạm tính của sản phẩm nhập từ lệnh (thiết kế GĐ 3 mục 5.4), VND cho một đơn vị cơ sở, scale 4: giá kế hoạch hiệu lực ở ngày phiếu;
 * không có thì tính từ định mức của lệnh theo giá tồn hiện tại, trừ phế liệu dự kiến, cộng đơn giá khoán các công đoạn. Vật tư hết tồn lấy
 * giá xuất bình quân của chính lệnh. Lệnh đang làm đầu kỳ phải có giá kế hoạch: định mức của nó chỉ là vật tư còn phải xuất. Chứng từ giá thành điều chỉnh về giá thật cuối tháng.
 */
@Component
class ProvisionalCost {

    private final PlannedCostService plannedCosts;
    private final InventoryApi inventory;
    private final OrderCounters counters;

    ProvisionalCost(PlannedCostService plannedCosts, InventoryApi inventory, OrderCounters counters) {
        this.plannedCosts = plannedCosts;
        this.inventory = inventory;
        this.counters = counters;
    }

    /** @throws BusinessException {@code PLANNED_COST_MISSING} khi không ra giá dương */
    @Transactional(propagation = Propagation.MANDATORY)
    BigDecimal unitCost(OrderCounters.OrderRow order, LocalDate onDate) {
        return plannedCosts
                .findEffective(order.itemId(), onDate)
                .map(PlannedCost::getUnitCost)
                .orElseGet(() -> computed(order));
    }

    private BigDecimal computed(OrderCounters.OrderRow order) {
        if (order.opening()) {
            throw new BusinessException(
                    ManufacturingErrorCode.PLANNED_COST_MISSING,
                    "Sản phẩm của lệnh đang làm đầu kỳ chưa có giá kế hoạch: kế toán nhập giá kế hoạch rồi thử lại.");
        }
        BigDecimal materials = BigDecimal.ZERO;
        for (OrderCounters.MaterialRow line : counters.materials(order.id())) {
            BigDecimal estimate = line.estimatedUnitValue();
            if (line.kind() == BomLineKind.SCRAP) {
                if (estimate != null) {
                    materials = materials.subtract(line.requiredQuantity().multiply(estimate));
                }
            } else {
                materials = materials.add(materialValue(line, order.materialWarehouseId()));
            }
        }
        BigDecimal unitCost = Amounts.divide(materials, order.quantity(), Amounts.UNIT_PRICE_SCALE);
        for (OrderCounters.OperationRow operation : counters.operations(order.id())) {
            unitCost = unitCost.add(operation.pieceRate());
        }
        if (unitCost.signum() <= 0) {
            throw new BusinessException(
                    ManufacturingErrorCode.PLANNED_COST_MISSING,
                    "Sản phẩm chưa có giá kế hoạch và vật tư của lệnh chưa có giá để tự tính: kế toán nhập giá kế hoạch rồi thử lại.");
        }
        return unitCost;
    }

    /** Giá trị định mức của một dòng vật tư: nhân trước chia sau để không mất phần lẻ của đơn giá. */
    private BigDecimal materialValue(OrderCounters.MaterialRow line, UUID warehouseId) {
        InventoryApi.StockOnHand stock = inventory.onHand(line.itemId(), warehouseId);
        if (stock.quantity().signum() > 0) {
            return Amounts.divide(
                    line.requiredQuantity().multiply(stock.value()), stock.quantity(), Amounts.UNIT_PRICE_SCALE);
        }
        return line.issuedQuantity().signum() == 0
                ? BigDecimal.ZERO
                : Amounts.divide(
                        line.requiredQuantity().multiply(line.issuedAmount()),
                        line.issuedQuantity(),
                        Amounts.UNIT_PRICE_SCALE);
    }
}
