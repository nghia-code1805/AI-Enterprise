package vn.mep.accounting.internal.costing;

import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Tiêu thức chia 622, 627 của từng đơn vị (Q-10). Đổi tiêu thức chỉ ảnh hưởng chứng từ giá thành chưa ghi sổ: chứng từ đang chờ duyệt
 * thành {@code COSTING_STALE}.
 */
@Service
public class CostAllocationBasisService {

    static final String TOPIC = "acc.cost_allocation_basis";

    private final CostAllocationBasisRepository bases;
    private final OrgUnitDirectory orgUnits;
    private final AccountingLocks locks;
    private final PlatformApi platform;

    CostAllocationBasisService(
            CostAllocationBasisRepository bases,
            OrgUnitDirectory orgUnits,
            AccountingLocks locks,
            PlatformApi platform) {
        this.bases = bases;
        this.orgUnits = orgUnits;
        this.locks = locks;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('accounting.costing:read')")
    @Transactional(readOnly = true)
    public List<CostAllocationBasis> list() {
        return bases.findAllByOrderByOrgUnitIdAscElementAsc();
    }

    /** @throws BusinessException {@code VALIDATION}; {@code CONFLICT} khi đơn vị đã có tiêu thức cho khoản mục này */
    @PreAuthorize("hasAuthority('accounting.costing:create')")
    @Transactional
    public CostAllocationBasis create(UUID orgUnitId, CostElement element, AllocationBasis basis) {
        if (element == CostElement.MATERIAL) {
            throw invalid("element", "Nguyên vật liệu trực tiếp luôn ghi theo lệnh, không chia.");
        }
        if (!orgUnits.existsActive(orgUnitId)) {
            throw invalid("orgUnitId", "Đơn vị không có hoặc đã ngừng dùng.");
        }
        locks.exclusive(TOPIC);
        if (bases.existsByOrgUnitIdAndElement(orgUnitId, element)) {
            throw new BusinessException(
                    CommonErrorCode.CONFLICT, "Đơn vị đã có tiêu thức cho khoản mục này; sửa tiêu thức đang có.");
        }
        return saved(new CostAllocationBasis(orgUnitId, element, basis));
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('accounting.costing:create')")
    @Transactional
    public CostAllocationBasis update(UUID id, long expectedVersion, AllocationBasis basis) {
        CostAllocationBasis found = find(id, expectedVersion);
        found.change(basis);
        return saved(found);
    }

    /** Xóa để đơn vị trở lại chia theo giờ công. */
    @PreAuthorize("hasAuthority('accounting.costing:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        bases.delete(find(id, expectedVersion));
        bases.flush();
        platform.notifyChange(TOPIC, id);
    }

    private CostAllocationBasis find(UUID id, long expectedVersion) {
        CostAllocationBasis found = bases.findById(id)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy tiêu thức chia chi phí " + id));
        ETags.requireVersion(found, expectedVersion);
        return found;
    }

    private CostAllocationBasis saved(CostAllocationBasis basis) {
        CostAllocationBasis saved = bases.saveAndFlush(basis);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                CommonErrorCode.VALIDATION,
                "Tiêu thức chia chi phí không hợp lệ.",
                List.of(new FieldViolation(field, message)));
    }
}
