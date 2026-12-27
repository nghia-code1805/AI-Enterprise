package vn.mep.maintenance.internal.order;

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
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.InventoryApi;
import vn.mep.maintenance.internal.MaintenanceErrorCode;
import vn.mep.maintenance.internal.MaintenanceLock;
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.maintenance.internal.equipment.EquipmentRepository;
import vn.mep.maintenance.internal.equipment.MeterService;
import vn.mep.maintenance.internal.part.PartInput;
import vn.mep.maintenance.internal.part.PartLine;
import vn.mep.maintenance.internal.part.PartRules;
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
import vn.mep.purchasing.PurchasingApi;

/** Phiếu bảo trì (thiết kế GĐ 5 lát 4 mục 5; quyền {@code maintenance.order:read|create|update|cancel}). */
@Service
public class MaintenanceOrderService {

    private final MaintenanceOrderRepository orders;
    private final MaintenanceOrderFactory factory;
    private final OrderPartRepository parts;
    private final OrderPartLedger partLedger;
    private final PartRules partRules;
    private final OrderServiceLineRepository services;
    private final InventoryApi inventory;
    private final PurchasingApi purchasing;
    private final EntityManager entityManager;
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
            OrderPartRepository parts,
            OrderPartLedger partLedger,
            PartRules partRules,
            OrderServiceLineRepository services,
            InventoryApi inventory,
            PurchasingApi purchasing,
            EntityManager entityManager,
            MaintenancePlanRepository plans,
            EquipmentRepository equipment,
            MeterService meters,
            MaintenanceLock lock,
            MasterDataApi masterData,
            PlatformApi platform,
            Clock clock) {
        this.orders = orders;
        this.factory = factory;
        this.parts = parts;
        this.partLedger = partLedger;
        this.partRules = partRules;
        this.services = services;
        this.inventory = inventory;
        this.purchasing = purchasing;
        this.entityManager = entityManager;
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
        requireNoPendingStockMove(order);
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
        requireNoPendingStockMove(order);
        if (partLedger.anyIssued(id)) {
            throw new BusinessException(
                    MaintenanceErrorCode.ORDER_IN_USE,
                    "Phiếu " + order.getCode() + " đã xuất phụ tùng: đảo phiếu xuất trước, hoặc hoàn thành phiếu.");
        }
        if (services.allOf(id).stream().anyMatch(line -> line.getRemovedAt() == null)) {
            throw new BusinessException(
                    MaintenanceErrorCode.ORDER_IN_USE,
                    "Phiếu " + order.getCode() + " đã gắn hóa đơn dịch vụ: gỡ ra trước, hoặc hoàn thành phiếu.");
        }
        order.cancel(reason, CurrentUser.require().userId(), clock.instant());
        MaintenancePlan plan = planOf(order);
        if (plan != null) {
            LocalDate today = LocalDate.now(clock);
            plan.skip(today, meters.totalHours(order.getEquipmentId(), today).orElse(null));
            savedPlan(plan);
        }
        return saved(order);
    }

    /** Danh sách phụ tùng của phiếu. */
    public record OrderParts(MaintenanceOrder order, List<OrderPart> lines) {}

    @PreAuthorize("hasAuthority('maintenance.order:read')")
    @Transactional(readOnly = true)
    public OrderParts parts(UUID id) {
        return new OrderParts(find(id), parts.of(id));
    }

    /**
     * Thay cả danh sách phụ tùng của phiếu đang mở; không giảm được xuống dưới số đã xuất.
     *
     * @throws BusinessException {@code PARTS_INVALID}, {@code ORDER_CLOSED}, {@code CONFLICT}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('maintenance.order:update')")
    @Transactional
    public OrderParts replaceParts(UUID id, long expectedVersion, @Nullable UUID warehouseId, List<PartInput> wanted) {
        MaintenanceOrder order = openForWrite(id, expectedVersion, "maintenance.order:update");
        List<FieldViolation> violations = new ArrayList<>(partRules.violations(warehouseId, wanted));
        List<OrderPart> current = parts.allOf(id);
        for (OrderPart line : current) {
            BigDecimal issued = line.getIssuedQuantity();
            int index = indexOf(wanted, line.getItemId());
            if (index < 0 && issued.signum() > 0) {
                violations.add(
                        new FieldViolation("parts", "Không bỏ được mặt hàng đã xuất kho; đảo phiếu xuất trước."));
            } else if (index >= 0 && wanted.get(index).quantity().compareTo(issued) < 0) {
                violations.add(new FieldViolation(
                        "parts[" + index + "].quantity",
                        "Đã xuất " + issued.stripTrailingZeros().toPlainString() + ", không giảm xuống dưới số này."));
            }
        }
        PartRules.requireValid(violations);
        entityManager.lock(order, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
        order.takePartsFrom(warehouseId);
        parts.saveAll(PartLine.merge(current, wanted, input -> new OrderPart(id, input)));
        return new OrderParts(saved(order), parts.of(id));
    }

    private static int indexOf(List<PartInput> wanted, UUID itemId) {
        for (int i = 0; i < wanted.size(); i++) {
            if (wanted.get(i).itemId().equals(itemId)) {
                return i;
            }
        }
        return -1;
    }

    @PreAuthorize("hasAuthority('maintenance.order:read')")
    @Transactional(readOnly = true)
    public List<OrderServiceLine> services(UUID id) {
        find(id);
        return services.allOf(id);
    }

    /**
     * Gắn một dòng hóa đơn dịch vụ đã ghi sổ, cho phiếu đang mở hoặc đã hoàn thành (hóa đơn thường về sau, TK-57).
     *
     * @throws BusinessException {@code SERVICE_INVALID}, {@code SERVICE_TAKEN}, {@code ORDER_CLOSED}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('maintenance.order:update')")
    @Transactional
    public OrderServiceLine attachService(UUID id, String invoiceDocNo, int lineNo) {
        MaintenanceOrder order = notCancelled(id);
        PurchasingApi.ServiceInvoiceLine line = purchasing
                .serviceInvoiceLine(invoiceDocNo, lineNo)
                .orElseThrow(() -> serviceInvalid(
                        "Hóa đơn " + invoiceDocNo + " không có dòng dịch vụ này, hoặc dòng là chi phí mua hàng."));
        if (line.reversed()) {
            throw serviceInvalid("Hóa đơn " + invoiceDocNo + " đã bị đảo.");
        }
        if (!line.posted()) {
            throw serviceInvalid("Hóa đơn " + invoiceDocNo + " chưa ghi sổ.");
        }
        if (line.expenseAccount().startsWith("811")) {
            throw serviceInvalid("Dòng " + lineNo + " của hóa đơn " + invoiceDocNo
                    + " là chi phí thanh lý tài sản (811), không phải chi phí bảo trì.");
        }
        OrderServiceLine attached = services.attached(line.lineId()).orElse(null);
        if (attached != null) {
            throw new BusinessException(
                    MaintenanceErrorCode.SERVICE_TAKEN,
                    "Dòng " + lineNo + " của hóa đơn " + invoiceDocNo + " đã gắn vào phiếu "
                            + find(attached.getMaintenanceOrderId()).getCode() + ".");
        }
        OrderServiceLine saved = services.saveAndFlush(new OrderServiceLine(order.requireId(), line));
        platform.notifyChange(MaintenanceOrderFactory.TOPIC, id);
        return saved;
    }

    /** Gỡ một dòng gắn nhầm; dòng hóa đơn đó gắn lại được cho phiếu khác. */
    @PreAuthorize("hasAuthority('maintenance.order:update')")
    @Transactional
    public OrderServiceLine removeService(UUID id, UUID serviceId, String reason) {
        notCancelled(id);
        OrderServiceLine line = services.findById(serviceId)
                .filter(row -> row.getMaintenanceOrderId().equals(id))
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy dịch vụ " + serviceId + " trên phiếu này"));
        if (line.getRemovedAt() != null) {
            throw serviceInvalid("Dòng này đã được gỡ.");
        }
        line.remove(CurrentUser.require().userId(), clock.instant(), reason);
        OrderServiceLine saved = services.saveAndFlush(line);
        platform.notifyChange(MaintenanceOrderFactory.TOPIC, id);
        return saved;
    }

    /** Ghi số chứng từ 242 hoặc ghi tăng của sửa chữa lớn; kế toán lập sau nên phiếu đã hoàn thành vẫn ghi được. */
    @PreAuthorize("hasAuthority('maintenance.order:update')")
    @Transactional
    public MaintenanceOrder capitalDocument(UUID id, long expectedVersion, @Nullable String docNo) {
        MaintenanceOrder order = notCancelled(id);
        ETags.requireVersion(order, expectedVersion);
        order.capitalizedBy(docNo);
        return saved(order);
    }

    private MaintenanceOrder notCancelled(UUID id) {
        lock.acquire();
        MaintenanceOrder order = find(id);
        requireScope("maintenance.order:update", machineOf(order.getEquipmentId()));
        if (order.getStatus() == MaintenanceOrderStatus.CANCELLED) {
            throw new BusinessException(MaintenanceErrorCode.ORDER_CLOSED, "Phiếu " + order.getCode() + " đã hủy.");
        }
        return order;
    }

    private void requireNoPendingStockMove(MaintenanceOrder order) {
        if (inventory.hasUnpostedMoves(OrderPartStockSource.DOCUMENT_TYPE, order.requireId())) {
            throw new BusinessException(
                    MaintenanceErrorCode.ORDER_IN_USE,
                    "Phiếu " + order.getCode()
                            + " còn phiếu xuất phụ tùng chưa ghi sổ: duyệt hoặc xóa phiếu đó trước.");
        }
    }

    private static BusinessException serviceInvalid(String message) {
        return new BusinessException(
                MaintenanceErrorCode.SERVICE_INVALID,
                "Không gắn được dịch vụ này.",
                List.of(new FieldViolation("invoiceDocNo", message)));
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
