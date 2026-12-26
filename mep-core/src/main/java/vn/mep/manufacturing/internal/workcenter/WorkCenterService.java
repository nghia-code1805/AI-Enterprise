package vn.mep.manufacturing.internal.workcenter;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Trung tâm công việc (thiết kế GĐ 3 mục 4): xem ({@code manufacturing.work-center:read}), tạo ({@code :create}), sửa và ngừng dùng
 * ({@code :update}). Thuộc một phân xưởng đang dùng. Không ngừng dùng được khi còn trên quy trình đang dùng.
 */
@Service
public class WorkCenterService {

    static final String TOPIC = "mfg.work_center";

    private final WorkCenterRepository workCenters;
    private final WorkCenterCapacityRepository capacities;
    private final CapacityDays capacityDays;
    private final MasterDataApi masterData;
    private final ManufacturingLocks locks;
    private final PlatformApi platform;

    WorkCenterService(
            WorkCenterRepository workCenters,
            WorkCenterCapacityRepository capacities,
            CapacityDays capacityDays,
            MasterDataApi masterData,
            ManufacturingLocks locks,
            PlatformApi platform) {
        this.workCenters = workCenters;
        this.capacities = capacities;
        this.capacityDays = capacityDays;
        this.masterData = masterData;
        this.locks = locks;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('manufacturing.work-center:read')")
    @Transactional(readOnly = true)
    public Page<WorkCenter> page(@Nullable UUID orgUnitId, Pageable pageable) {
        return orgUnitId == null ? workCenters.findAll(pageable) : workCenters.findByOrgUnitId(orgUnitId, pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.work-center:read')")
    @Transactional(readOnly = true)
    public WorkCenter get(UUID id) {
        return workCenters.findById(id).orElseThrow(() -> notFound(id));
    }

    /** @throws BusinessException {@code WORK_CENTER_CODE_TAKEN}, {@code WORK_CENTER_INVALID} */
    @PreAuthorize("hasAuthority('manufacturing.work-center:create')")
    @Transactional
    public WorkCenter create(String code, String name, UUID orgUnitId) {
        locks.lock(TOPIC);
        if (workCenters.findByCodeIgnoreCase(code).isPresent()) {
            throw new BusinessException(
                    ManufacturingErrorCode.WORK_CENTER_CODE_TAKEN,
                    "Mã trung tâm công việc \"" + code + "\" đã được dùng.");
        }
        requireWorkshop(orgUnitId);
        WorkCenter saved = workCenters.saveAndFlush(new WorkCenter(code, name, orgUnitId));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /** @throws BusinessException {@code WORK_CENTER_IN_USE}, {@code WORK_CENTER_INVALID}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('manufacturing.work-center:update')")
    @Transactional
    public WorkCenter update(UUID id, long expectedVersion, String name, WorkCenterStatus status) {
        // Khóa năng lực trước khóa dòng, cùng thứ tự với CapacityService.
        locks.lock(CapacityService.LOCK);
        WorkCenter workCenter = workCenters.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(workCenter, expectedVersion);
        if (status == WorkCenterStatus.INACTIVE
                && workCenter.getStatus() == WorkCenterStatus.ACTIVE
                && workCenters.onActiveRouting(id)) {
            throw new BusinessException(
                    ManufacturingErrorCode.WORK_CENTER_IN_USE,
                    "Trung tâm công việc " + workCenter.getCode() + " còn trên quy trình công đoạn đang dùng.");
        }
        if (status == WorkCenterStatus.ACTIVE && workCenter.getStatus() == WorkCenterStatus.INACTIVE) {
            requireWorkshop(workCenter.getOrgUnitId());
        }
        if (status != workCenter.getStatus()) {
            capacities.findByWorkCenterId(id).ifPresent(capacityDays::closePast);
        }
        workCenter.update(name, status);
        WorkCenter saved = workCenters.saveAndFlush(workCenter);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    private void requireWorkshop(UUID orgUnitId) {
        if (!masterData.workshopUsable(orgUnitId)) {
            throw new BusinessException(
                    ManufacturingErrorCode.WORK_CENTER_INVALID,
                    "Trung tâm công việc không hợp lệ.",
                    List.of(new FieldViolation("orgUnitId", "Đơn vị phải là phân xưởng đang dùng.")));
        }
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy trung tâm công việc " + id);
    }
}
