package vn.mep.manufacturing.internal.planning;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ProducedItems;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Giá kế hoạch (Q-7): kế toán nhập ({@code manufacturing.planned-cost:create}) và xem ({@code :read}); quyền nhạy cảm vì lộ giá vốn. */
@Service
public class PlannedCostService {

    static final String TOPIC = "mfg.planned_cost";

    private final PlannedCostRepository costs;
    private final MasterDataApi masterData;
    private final PlatformApi platform;

    PlannedCostService(PlannedCostRepository costs, MasterDataApi masterData, PlatformApi platform) {
        this.costs = costs;
        this.masterData = masterData;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('manufacturing.planned-cost:read')")
    @Transactional(readOnly = true)
    public Page<PlannedCost> page(@Nullable UUID itemId, Pageable pageable) {
        return itemId == null ? costs.findAll(pageable) : costs.findByItemId(itemId, pageable);
    }

    /** Giá hiệu lực của mặt hàng ở {@code onDate}. @throws BusinessException {@code NOT_FOUND} khi chưa có */
    @PreAuthorize("hasAuthority('manufacturing.planned-cost:read')")
    @Transactional(readOnly = true)
    public PlannedCost effective(UUID itemId, LocalDate onDate) {
        return findEffective(itemId, onDate)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Mặt hàng chưa có giá kế hoạch ở ngày " + onDate + "."));
    }

    /** Như {@link #effective} nhưng không kiểm quyền: cho giá tạm tính của phiếu nhập sản phẩm. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<PlannedCost> findEffective(UUID itemId, LocalDate onDate) {
        return costs.findFirstByItemIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDescSeqDesc(itemId, onDate);
    }

    /** @throws BusinessException {@code PLANNED_COST_INVALID} */
    @PreAuthorize("hasAuthority('manufacturing.planned-cost:create')")
    @Transactional
    public PlannedCost create(UUID itemId, LocalDate effectiveFrom, BigDecimal unitCost) {
        List<FieldViolation> violations = new ArrayList<>();
        ProducedItems.check(masterData, itemId, violations);
        if (unitCost.signum() <= 0) {
            violations.add(new FieldViolation("unitCost", "Giá kế hoạch lớn hơn 0."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.PLANNED_COST_INVALID, "Giá kế hoạch không hợp lệ.", violations);
        }
        PlannedCost saved = costs.saveAndFlush(new PlannedCost(itemId, effectiveFrom, unitCost));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }
}
