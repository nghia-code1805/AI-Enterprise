package vn.mep.maintenance.internal.order;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.maintenance.internal.MaintenanceErrorCode;
import vn.mep.maintenance.internal.MaintenanceLock;
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.maintenance.internal.equipment.EquipmentRepository;
import vn.mep.maintenance.internal.equipment.MeterService;
import vn.mep.maintenance.internal.plan.HourSource;
import vn.mep.maintenance.internal.plan.MaintenancePlan;
import vn.mep.maintenance.internal.plan.MaintenancePlanRepository;
import vn.mep.maintenance.internal.plan.MaintenancePlanService;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/** Phiếu bảo trì (thiết kế GĐ 5 lát 4 mục 5; quyền {@code maintenance.order:read|create|update|cancel}). */
@Service
public class MaintenanceOrderService {

    private final MaintenanceOrderRepository orders;
    private final MaintenanceOrderFactory factory;
    private final MaintenancePlanRepository plans;
    private final EquipmentRepository equipment;
    private final MeterService meters;
    private final MaintenanceLock lock;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final Clock clock;

    MaintenanceOrderService(
            MaintenanceOrderRepository orders,
            MaintenanceOrderFactory factory,
            MaintenancePlanRepository plans,
            EquipmentRepository equipment,
            MeterService meters,
            MaintenanceLock lock,
            MasterDataApi masterData,
            PlatformApi platform,
            Clock clock) {
        this.orders = orders;
        this.factory = factory;
        this.plans = plans;
        this.equipment = equipment;
        this.meters = meters;
        this.lock = lock;
        this.masterData = masterData;
        this.platform = platform;
        this.clock = clock;
    }

    /** Điều kiện lọc danh sách; {@code overdue} là chỉ phiếu còn mở đã quá hạn. */
    public record Filter(
            @Nullable UUID equipmentId,
            @Nullable UUID planId,
            @Nullable MaintenanceOrderKind kind,
            @Nullable MaintenanceOrderStatus status,
            boolean overdue) {}

    /** Kết quả làm; {@code meterReading} là chỉ số đồng hồ ngày làm xong. */
    public record Completion(
            LocalDate doneOn,
            String workDone,
            @Nullable BigDecimal laborHours,
            @Nullable BigDecimal meterReading) {}

    @PreAuthorize("hasAuthority('maintenance.order:read')")
    @Transactional(readOnly = true)
    public Page<MaintenanceOrder> page(Filter filter, Pageable pageable) {
        return orders.page(
                filter.equipmentId(),
                filter.planId(),
                filter.kind(),
                filter.status(),
                filter.overdue() ? LocalDate.now(clock) : null,
                pageable);
    }

    @PreAuthorize("hasAuthority('maintenance.order:read')")
    @Transactional(readOnly = true)
    public MaintenanceOrder get(UUID id) {
        return find(id);
    }

    /** Phiếu sửa chữa. */
    @PreAuthorize("hasAuthority('maintenance.order:create')")
    @Transactional
    public MaintenanceOrder createRepair(UUID equipmentId, MaintenanceOrder.Content content) {
        lock.acquire();
        Equipment machine = equipment
                .findById(equipmentId)
                .filter(row -> row.getStatus() == UsageStatus.ACTIVE)
                .orElseThrow(() -> invalid("equipmentId", "Thiết bị không có hoặc đã ngừng dùng."));
        requireScope("maintenance.order:create", machine);
        return factory.repair(equipmentId, content);
    }

    /** Lập sớm phiếu của kỳ này từ kế hoạch; việc phải làm chép từ kế hoạch. */
    @PreAuthorize("hasAuthority('maintenance.order:create')")
    @Transactional
    public MaintenanceOrder createFromPlan(UUID planId, @Nullable LocalDate plannedOn) {
        lock.acquire();
        MaintenancePlan plan = plans.findById(planId)
                .filter(row -> row.getStatus() == UsageStatus.ACTIVE)
                .orElseThrow(() -> invalid("planId", "Kế hoạch không có hoặc đã ngừng dùng."));
        requireScope("maintenance.order:create", machineOf(plan.getEquipmentId()));
        if (plans.openOrderOf(planId).isPresent()) {
            throw new BusinessException(
                    MaintenanceErrorCode.ORDER_ALREADY_OPEN, "Kế hoạch " + plan.getCode() + " đã có phiếu đang mở.");
        }
        return factory.periodic(plan, MaintenanceDueReason.EARLY, plannedOn);
    }

    @PreAuthorize("hasAuthority('maintenance.order:update')")
    @Transactional
    public MaintenanceOrder update(UUID id, long expectedVersion, MaintenanceOrder.Content content) {
        MaintenanceOrder order = openForWrite(id, expectedVersion, "maintenance.order:update");
        order.change(content);
        return saved(order);
    }

    /** Hoàn thành; kỳ sau của kế hoạch tính từ ngày làm xong thật (TK-51). */
    @PreAuthorize("hasAuthority('maintenance.order:update')")
    @Transactional
    public MaintenanceOrder complete(UUID id, long expectedVersion, Completion completion) {
        MaintenanceOrder order = openForWrite(id, expectedVersion, "maintenance.order:update");
        LocalDate day = completion.doneOn();
        if (day.isAfter(LocalDate.now(clock))) {
            throw invalid("doneOn", "Ngày làm xong không được ở tương lai.");
        }
        MaintenancePlan plan = planOf(order);
        if (plan != null && day.isBefore(plan.getCycleStartOn())) {
            throw invalid(
                    "doneOn", "Ngày làm xong không được trước lần làm gần nhất (" + plan.getCycleStartOn() + ").");
        }
        Equipment machine = machineOf(order.getEquipmentId());
        BigDecimal reading = completion.meterReading();
        if (reading != null) {
            meters.recordForOrder(machine, day, reading, id);
        } else if (plan != null
                && plan.getHourSource() == HourSource.METER
                && !meters.readOn(machine.requireId(), day)) {
            throw invalid("meterReading", "Kế hoạch tính theo đồng hồ nên phải nhập chỉ số ngày làm xong.");
        }
        order.complete(
                day,
                completion.workDone(),
                completion.laborHours(),
                CurrentUser.require().userId(),
                clock.instant());
        if (plan != null) {
            plan.done(day, meters.totalHours(machine.requireId(), day).orElse(null));
            savedPlan(plan);
        }
        return saved(order);
    }

    /** Hủy; phiếu định kỳ bị hủy là bỏ qua kỳ này, kỳ sau tính từ hôm nay (TK-53). */
    @PreAuthorize("hasAuthority('maintenance.order:cancel')")
    @Transactional
    public MaintenanceOrder cancel(UUID id, long expectedVersion, String reason) {
        MaintenanceOrder order = openForWrite(id, expectedVersion, "maintenance.order:cancel");
        order.cancel(reason, CurrentUser.require().userId(), clock.instant());
        MaintenancePlan plan = planOf(order);
        if (plan != null) {
            LocalDate today = LocalDate.now(clock);
            plan.skip(today, meters.totalHours(order.getEquipmentId(), today).orElse(null));
            savedPlan(plan);
        }
        return saved(order);
    }

    private MaintenanceOrder openForWrite(UUID id, long expectedVersion, String permission) {
        lock.acquire();
        MaintenanceOrder order = find(id);
        ETags.requireVersion(order, expectedVersion);
        requireScope(permission, machineOf(order.getEquipmentId()));
        if (order.getStatus() != MaintenanceOrderStatus.OPEN) {
            throw new BusinessException(
                    MaintenanceErrorCode.ORDER_CLOSED, "Phiếu " + order.getCode() + " đã hoàn thành hoặc đã hủy.");
        }
        return order;
    }

    private void requireScope(String permission, Equipment machine) {
        masterData.requireWriteScope(permission, machine.getOrgUnitId(), "thiết bị " + machine.getCode());
    }

    private Equipment machineOf(UUID equipmentId) {
        return equipment
                .findById(equipmentId)
                .orElseThrow(() -> new IllegalStateException("Mất thiết bị " + equipmentId));
    }

    private @Nullable MaintenancePlan planOf(MaintenanceOrder order) {
        UUID planId = order.getMaintenancePlanId();
        return planId == null
                ? null
                : plans.findById(planId).orElseThrow(() -> new IllegalStateException("Mất kế hoạch " + planId));
    }

    private void savedPlan(MaintenancePlan plan) {
        plans.saveAndFlush(plan);
        platform.notifyChange(MaintenancePlanService.TOPIC, plan.requireId());
    }

    private MaintenanceOrder saved(MaintenanceOrder order) {
        MaintenanceOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(MaintenanceOrderFactory.TOPIC, saved.requireId());
        return saved;
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                MaintenanceErrorCode.ORDER_INVALID,
                "Phiếu bảo trì không hợp lệ.",
                List.of(new FieldViolation(field, message)));
    }

    private MaintenanceOrder find(UUID id) {
        return orders.findById(id)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy phiếu bảo trì " + id));
    }
}
