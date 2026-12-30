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
import vn.mep.manufacturing.internal.setting.ProductionSettingService;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Xuất nguyên vật liệu cho lệnh (MFG-ISS; đảo là MFG-RET). Đã xuất trừ đã trả cộng phiếu này vượt {@code định mức × (1 + mức cho phép)} thì
 * phiếu là ngoại lệ và đi luồng duyệt {@code STOCK_ISSUE_OVER_NORM}; phiếu đi luồng thường mà lúc duyệt đã thành vượt (phiếu khác vừa xuất
 * trước) bị từ chối. Đảo phiếu xuất bị chặn khi phần xuất còn lại không đủ cho số đã trả.
 */
@Component
class MaterialIssueSource extends OrderStockSource {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final ProductionSettingService settings;

    MaterialIssueSource(
            OrderCounters counters, MasterDataApi masterData, PlatformApi platform, ProductionSettingService settings) {
        super(
                counters,
                masterData,
                platform,
                MoveType.PRODUCTION_ISSUE,
                ProductionStockMoved.EVENT_TYPE_ISSUE,
                ProductionStockMoved.EVENT_TYPE_RETURN);
        this.settings = settings;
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
                                line.requiredQuantity().subtract(line.netQuantity()),
                                null))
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
        // Lúc trình chưa biết phiếu đi luồng nào: kho hỏi needsException ngay sau đó.
        if (phase == CheckPhase.SUBMIT || move.sourceException()) {
            return;
        }
        List<FieldViolation> violations = overNorm(order, move);
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.ISSUE_EXCEEDS_NORM,
                    "Phiếu xuất nay vượt định mức của lệnh: trả về nháp rồi trình lại để đi luồng duyệt xuất vượt.",
                    violations);
        }
    }

    @Override
    public boolean needsException(StockMoveView move) {
        return !overNorm(counters.lock(move.sourceDocId()), move).isEmpty();
    }

    private List<FieldViolation> overNorm(OrderCounters.OrderRow order, StockMoveView move) {
        BigDecimal limitPercent = HUNDRED.add(settings.limits().overIssuePercent());
        Map<UUID, BigDecimal> requested = requested(move);
        List<FieldViolation> violations = new ArrayList<>();
        for (OrderCounters.MaterialRow line : materials(order.id(), BomLineKind.MATERIAL)) {
            BigDecimal quantity = requested.get(line.id());
            if (quantity == null) {
                continue;
            }
            BigDecimal after = line.netQuantity().add(quantity);
            if (after.multiply(HUNDRED).compareTo(line.requiredQuantity().multiply(limitPercent)) > 0) {
                violations.add(new FieldViolation(
                        "lines",
                        "Dòng " + line.lineNo() + " của lệnh có định mức " + plain(line.requiredQuantity())
                                + ", tính cả phiếu này đã xuất " + plain(after) + "."));
            }
        }
        return violations;
    }

    @Override
    void checkReversal(OrderCounters.OrderRow order, UUID originalMoveId) {
        Map<UUID, OrderCounters.MaterialRow> materials = new HashMap<>();
        for (OrderCounters.MaterialRow line : materials(order.id(), BomLineKind.MATERIAL)) {
            materials.put(line.id(), line);
        }
        Map<UUID, BigDecimal> quantities = new HashMap<>();
        Map<UUID, BigDecimal> amounts = new HashMap<>();
        for (OrderCounters.StockLine line : counters.stockLines(originalMoveId)) {
            UUID materialId = Objects.requireNonNull(line.materialLineId(), "materialLineId");
            quantities.merge(materialId, line.baseQuantity(), BigDecimal::add);
            amounts.merge(materialId, line.amount(), BigDecimal::add);
        }
        for (Map.Entry<UUID, BigDecimal> entry : quantities.entrySet()) {
            OrderCounters.MaterialRow line = Objects.requireNonNull(materials.get(entry.getKey()), "materialLine");
            BigDecimal quantityLeft = line.netQuantity().subtract(entry.getValue());
            BigDecimal amountLeft = line.netAmount().subtract(amounts.getOrDefault(entry.getKey(), BigDecimal.ZERO));
            // Hết hàng ở xưởng thì giá trị cũng phải hết, nếu không 621 của lệnh treo một số tiền không có hàng.
            if (quantityLeft.signum() < 0
                    || amountLeft.signum() < 0
                    || (quantityLeft.signum() == 0 && amountLeft.signum() != 0)) {
                throw new BusinessException(
                        ManufacturingErrorCode.MOVE_NOT_REVERSIBLE,
                        "Nguyên vật liệu ở dòng " + line.lineNo()
                                + " của lệnh đã trả kho một phần: đảo phiếu trả trước rồi mới đảo phiếu xuất.");
            }
        }
    }
}
