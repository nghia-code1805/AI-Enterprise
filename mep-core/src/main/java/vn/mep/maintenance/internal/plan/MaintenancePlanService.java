package vn.mep.maintenance.internal.plan;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.maintenance.internal.MaintenanceErrorCode;
import vn.mep.maintenance.internal.MaintenanceLock;
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.maintenance.internal.equipment.EquipmentRepository;
import vn.mep.maintenance.internal.equipment.EquipmentRetirement;
import vn.mep.maintenance.internal.equipment.MeterService;
import vn.mep.maintenance.internal.part.PartInput;
import vn.mep.maintenance.internal.part.PartLine;
import vn.mep.maintenance.internal.part.PartRules;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/** Kế hoạch bảo trì định kỳ (thiết kế GĐ 5 lát 4 mục 4; quyền {@code maintenance.plan:read|create|update}). */
@Service
public class MaintenancePlanService implements EquipmentRetirement {

    public static final String TOPIC = "mnt.maintenance_plan";

    private final MaintenancePlanRepository plans;
    private final PlanPartRepository parts;
    private final PartRules partRules;
    private final EntityManager entityManager;
    private final EquipmentRepository equipment;
    private final MeterService meters;
    private final PlanHours hours;
    private final MaintenanceLock lock;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final Clock clock;

    MaintenancePlanService(
            MaintenancePlanRepository plans,
            PlanPartRepository parts,
            PartRules partRules,
            EntityManager entityManager,
            EquipmentRepository equipment,
            MeterService meters,
            PlanHours hours,
            MaintenanceLock lock,
            MasterDataApi masterData,
            PlatformApi platform,
            Clock clock) {
        this.plans = plans;
        this.parts = parts;
        this.partRules = partRules;
        this.entityManager = entityManager;
        this.equipment = equipment;
        this.meters = meters;
        this.hours = hours;
        this.lock = lock;
        this.masterData = masterData;
        this.platform = platform;
        this.clock = clock;
    }

    /** @param hoursUsed giờ máy đã chạy từ mốc của kỳ; trống khi kế hoạch chỉ tính theo ngày */
    public record PlanDetail(MaintenancePlan plan, @Nullable BigDecimal hoursUsed) {}

    @PreAuthorize("hasAuthority('maintenance.plan:read')")
    @Transactional(readOnly = true)
    public Page<MaintenancePlan> page(@Nullable UUID equipmentId, @Nullable UsageStatus status, Pageable pageable) {
        return plans.page(equipmentId, status, pageable);
    }

    @PreAuthorize("hasAuthority('maintenance.plan:read')")
    @Transactional(readOnly = true)
    public PlanDetail get(UUID id) {
        return detail(find(id));
    }

    /** @throws BusinessException {@code CODE_TAKEN}, {@code PLAN_INVALID}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('maintenance.plan:create')")
    @Transactional
    public PlanDetail create(String code, UUID equipmentId, MaintenancePlan.Content content) {
        lock.acquire();
        if (codeTaken(code)) {
            throw new BusinessException(MaintenanceErrorCode.CODE_TAKEN, "Mã kế hoạch \"" + code + "\" đã được dùng.");
        }
        requireValid(violations(equipmentId, content, UsageStatus.ACTIVE));
        requireScope("maintenance.plan:create", equipmentId, code);
        return saved(new MaintenancePlan(code, equipmentId, content, startHours(equipmentId, content)));
    }

    /** @throws BusinessException {@code PLAN_INVALID}, {@code CONFLICT}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('maintenance.plan:update')")
    @Transactional
    public PlanDetail update(UUID id, long expectedVersion, MaintenancePlan.Content content, UsageStatus status) {
        lock.acquire();
        MaintenancePlan plan = find(id);
        ETags.requireVersion(plan, expectedVersion);
        requireScope("maintenance.plan:update", plan.getEquipmentId(), plan.getCode());
        requireValid(violations(plan.getEquipmentId(), content, status));
        if (status == UsageStatus.ACTIVE && plan.getStatus() != UsageStatus.ACTIVE) {
            // Lúc kế hoạch ngừng dùng thì mặt hàng, kho của nó ngừng dùng được.
            PartRules.requireValid(partRules.violations(
                    plan.getPartsWarehouseId(),
                    parts.of(id).stream().map(PlanPart::toInput).toList()));
        }
        plan.change(content, startHours(plan.getEquipmentId(), content), status);
        return saved(plan);
    }

    /** Danh sách phụ tùng dự kiến. */
    public record PlanParts(MaintenancePlan plan, List<PlanPart> lines) {}

    @PreAuthorize("hasAuthority('maintenance.plan:read')")
    @Transactional(readOnly = true)
    public PlanParts parts(UUID id) {
        return new PlanParts(find(id), parts.of(id));
    }

    /**
     * Thay cả danh sách phụ tùng dự kiến; phiếu đã lập không đổi theo.
     *
     * @throws BusinessException {@code PARTS_INVALID}, {@code CONFLICT}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('maintenance.plan:update')")
    @Transactional
    public PlanParts replaceParts(UUID id, long expectedVersion, @Nullable UUID warehouseId, List<PartInput> wanted) {
        lock.acquire();
        MaintenancePlan plan = find(id);
        ETags.requireVersion(plan, expectedVersion);
        requireScope("maintenance.plan:update", plan.getEquipmentId(), plan.getCode());
        PartRules.requireValid(partRules.violations(warehouseId, wanted));
        entityManager.lock(plan, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
        plan.takePartsFrom(warehouseId);
        parts.saveAll(PartLine.merge(parts.allOf(id), wanted, input -> new PlanPart(id, input)));
        plans.saveAndFlush(plan);
        platform.notifyChange(TOPIC, id);
        return new PlanParts(plan, parts.of(id));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void retired(UUID equipmentId) {
        for (MaintenancePlan plan : plans.activeOf(equipmentId)) {
            plan.retire();
            plans.saveAndFlush(plan);
            platform.notifyChange(TOPIC, plan.requireId());
        }
    }

    boolean codeTaken(String code) {
        return plans.ofCode(code).isPresent();
    }

    /** Lỗi của nội dung; kế hoạch ngừng dùng thì không xét thiết bị. */
    List<FieldViolation> violations(UUID equipmentId, MaintenancePlan.Content content, UsageStatus status) {
        List<FieldViolation> violations = new ArrayList<>();
        Integer days = content.intervalDays();
        boolean byHours = content.intervalHours() != null;
        if (days == null && !byHours) {
            violations.add(new FieldViolation("intervalDays", "Phải có chu kỳ theo ngày, theo giờ máy, hoặc cả hai."));
        }
        if (byHours != (content.hourSource() != null)) {
            violations.add(new FieldViolation("hourSource", "Nguồn giờ máy đi cùng chu kỳ theo giờ."));
        }
        if (days != null && content.leadDays() >= days) {
            violations.add(new FieldViolation("leadDays", "Số ngày báo trước phải nhỏ hơn chu kỳ."));
        }
        if (days == null && content.leadDays() > 0) {
            violations.add(new FieldViolation("leadDays", "Chỉ báo trước được với chu kỳ theo ngày."));
        }
        if (content.cycleStartOn().isAfter(LocalDate.now(clock))) {
            violations.add(new FieldViolation("cycleStartOn", "Ngày làm gần nhất không được ở tương lai."));
        }
        LocalDate due = content.nextDueOn();
        if (due != null && days == null) {
            violations.add(new FieldViolation("nextDueOn", "Chỉ đặt được ngày tới hạn khi có chu kỳ theo ngày."));
        } else if (due != null && due.isBefore(content.cycleStartOn())) {
            violations.add(new FieldViolation("nextDueOn", "Ngày tới hạn không được trước ngày làm gần nhất."));
        }
        Equipment machine = equipment.findById(equipmentId).orElse(null);
        if (machine == null || (status == UsageStatus.ACTIVE && machine.getStatus() != UsageStatus.ACTIVE)) {
            violations.add(new FieldViolation("equipmentId", "Thiết bị không có hoặc đã ngừng dùng."));
            return violations;
        }
        if (content.hourSource() == HourSource.METER && startHours(equipmentId, content) == null) {
            violations.add(new FieldViolation(
                    "hourSource", "Thiết bị chưa có chỉ số đồng hồ nào tới ngày làm gần nhất; ghi chỉ số trước."));
        }
        if (content.hourSource() == HourSource.WORK_CENTER && status == UsageStatus.ACTIVE) {
            UUID center = machine.getWorkCenterId();
            if (center == null) {
                violations.add(new FieldViolation("hourSource", "Thiết bị không thuộc trung tâm công việc nào."));
            } else if (equipment.othersActiveAt(center, equipmentId) > 0) {
                violations.add(
                        new FieldViolation(
                                "hourSource",
                                "Trung tâm công việc có nhiều thiết bị nên phiếu báo không cho biết giờ của từng máy; dùng đồng hồ."));
            }
        }
        return violations;
    }

    private @Nullable BigDecimal startHours(UUID equipmentId, MaintenancePlan.Content content) {
        return content.hourSource() == HourSource.METER
                ? meters.totalHours(equipmentId, content.cycleStartOn()).orElse(null)
                : null;
    }

    private static void requireValid(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    MaintenanceErrorCode.PLAN_INVALID,
                    "Kế hoạch bảo trì có " + violations.size() + " lỗi.",
                    violations);
        }
    }

    private void requireScope(String permission, UUID equipmentId, String code) {
        masterData.requireWriteScope(
                permission, equipment.getReferenceById(equipmentId).getOrgUnitId(), "kế hoạch bảo trì " + code);
    }

    private PlanDetail saved(MaintenancePlan plan) {
        MaintenancePlan saved = plans.saveAndFlush(plan);
        platform.notifyChange(TOPIC, saved.requireId());
        return detail(saved);
    }

    private PlanDetail detail(MaintenancePlan plan) {
        return new PlanDetail(plan, hours.used(plan, equipment.getReferenceById(plan.getEquipmentId())));
    }

    private MaintenancePlan find(UUID id) {
        return plans.findById(id)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy kế hoạch bảo trì " + id));
    }
}
