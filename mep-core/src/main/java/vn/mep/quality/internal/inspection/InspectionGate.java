package vn.mep.quality.internal.inspection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.ReceiptInspection;
import vn.mep.inventory.StockMoveView;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.quality.internal.QualityErrorCode;

/**
 * Chặn nhập kho hàng chưa qua kiểm tra (ADR 0055): dòng của mặt hàng có tiêu chuẩn đang dùng phải có phiếu kiểm tra đã kết luận, và số đạt,
 * số không đạt trên dòng đúng bằng lần kết luận sau cùng. Sửa số trên dòng sau khi kết luận thì phải kiểm lại.
 */
@Component
class InspectionGate implements ReceiptInspection {

    private final InspectionPlanRepository plans;
    private final InspectionRepository inspections;

    InspectionGate(InspectionPlanRepository plans, InspectionRepository inspections) {
        this.plans = plans;
        this.inspections = inspections;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void check(StockMoveView move, CheckPhase phase) {
        InspectionStage stage = move.moveType() == MoveType.PURCHASE ? InspectionStage.IQC : InspectionStage.FQC;
        Set<UUID> items = new HashSet<>();
        move.lines().forEach(line -> items.add(line.itemId()));
        Set<UUID> inspected = new HashSet<>(plans.itemsWith(stage, PlanStatus.ACTIVE, items));
        if (inspected.isEmpty()) {
            return;
        }
        Map<UUID, Inspection> latest = new HashMap<>();
        inspections
                .findByStockMoveLineIdInAndStatusOrderByConcludedAtAscIdAsc(
                        move.lines().stream().map(StockMoveView.Line::lineId).toList(), InspectionStatus.CONCLUDED)
                .forEach(inspection -> latest.put(inspection.getStockMoveLineId(), inspection));
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < move.lines().size(); i++) {
            StockMoveView.Line line = move.lines().get(i);
            if (inspected.contains(line.itemId())) {
                String problem = problem(line, latest.get(line.lineId()));
                if (problem != null) {
                    violations.add(new FieldViolation("lines[" + i + "]", problem));
                }
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    QualityErrorCode.INSPECTION_REQUIRED,
                    "Phiếu nhập có " + violations.size() + " dòng chưa khớp kết luận kiểm tra chất lượng.",
                    violations);
        }
    }

    private static @Nullable String problem(StockMoveView.Line line, @Nullable Inspection inspection) {
        if (inspection == null) {
            return "Mặt hàng có tiêu chuẩn kiểm tra: dòng này chưa có phiếu kiểm tra đã kết luận.";
        }
        if (!inspection.getItemId().equals(line.itemId())
                || !inspection.getUomId().equals(line.uomId())) {
            return "Dòng đã đổi mặt hàng hoặc đơn vị tính sau khi kiểm tra: phải kiểm lại.";
        }
        if (inspection.getAcceptedQuantity().compareTo(line.quantity()) != 0
                || inspection.getRejectedQuantity().compareTo(line.rejectedQuantity()) != 0) {
            return "Kết luận kiểm tra: đạt " + InspectionService.plain(inspection.getAcceptedQuantity())
                    + ", không đạt " + InspectionService.plain(inspection.getRejectedQuantity())
                    + ". Ghi đúng hai số này vào dòng, hoặc kiểm lại.";
        }
        return null;
    }
}
