package vn.mep.maintenance.internal.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.maintenance.internal.plan.MaintenancePlan;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Phiếu bảo trì, ánh xạ {@code mnt.maintenance_order}; phiếu làm việc, không phải chứng từ. Đóng rồi thì không mở lại. */
@Entity
@Table(schema = "mnt", name = "maintenance_order")
@AuditTrail
public class MaintenanceOrder extends TenantEntity {

    /** Phần sửa được khi phiếu còn mở. */
    public record Content(
            String description,
            @Nullable LocalDate plannedOn,
            @Nullable BigDecimal estimatedHours) {}

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private MaintenanceOrderKind kind;

    @Column(name = "equipment_id", nullable = false, updatable = false)
    private UUID equipmentId;

    @Column(name = "maintenance_plan_id", updatable = false)
    private @Nullable UUID maintenancePlanId;

    @Column(name = "due_on", updatable = false)
    private @Nullable LocalDate dueOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "due_reason", updatable = false)
    private @Nullable MaintenanceDueReason dueReason;

    @Column(name = "planned_on")
    private @Nullable LocalDate plannedOn;

    @Column(name = "estimated_hours", precision = 19, scale = 4)
    private @Nullable BigDecimal estimatedHours;

    @Column(name = "description", nullable = false, length = 2000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MaintenanceOrderStatus status = MaintenanceOrderStatus.OPEN;

    @Column(name = "done_on")
    private @Nullable LocalDate doneOn;

    @Column(name = "work_done", length = 2000)
    private @Nullable String workDone;

    @Column(name = "labor_hours", precision = 19, scale = 4)
    private @Nullable BigDecimal laborHours;

    @Column(name = "cancel_reason", length = 500)
    private @Nullable String cancelReason;

    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    @Column(name = "closed_by")
    private @Nullable UUID closedBy;

    @Column(name = "parts_warehouse_id")
    private @Nullable UUID partsWarehouseId;

    @Column(name = "capital_doc_no", length = 50)
    private @Nullable String capitalDocNo;

    /** Dành cho JPA. */
    protected MaintenanceOrder() {
        this.code = "";
        this.kind = MaintenanceOrderKind.REPAIR;
        this.equipmentId = new UUID(0, 0);
        this.description = "";
    }

    private MaintenanceOrder(String code, MaintenanceOrderKind kind, UUID equipmentId, Content content) {
        this.code = code;
        this.kind = kind;
        this.equipmentId = equipmentId;
        this.description = content.description();
        change(content);
    }

    static MaintenanceOrder repair(String code, UUID equipmentId, Content content) {
        return new MaintenanceOrder(code, MaintenanceOrderKind.REPAIR, equipmentId, content);
    }

    static MaintenanceOrder periodic(
            String code, MaintenancePlan plan, LocalDate dueOn, MaintenanceDueReason reason, Content content) {
        MaintenanceOrder order =
                new MaintenanceOrder(code, MaintenanceOrderKind.PERIODIC, plan.getEquipmentId(), content);
        order.maintenancePlanId = plan.requireId();
        order.dueOn = dueOn;
        order.dueReason = reason;
        order.partsWarehouseId = plan.getPartsWarehouseId();
        return order;
    }

    final void change(Content content) {
        this.description = content.description();
        this.plannedOn = content.plannedOn();
        this.estimatedHours = content.estimatedHours();
    }

    void complete(LocalDate day, String work, @Nullable BigDecimal hours, UUID by, Instant at) {
        this.status = MaintenanceOrderStatus.DONE;
        this.doneOn = day;
        this.workDone = work;
        this.laborHours = hours;
        this.closedBy = by;
        this.closedAt = at;
    }

    void cancel(String reason, UUID by, Instant at) {
        this.status = MaintenanceOrderStatus.CANCELLED;
        this.cancelReason = reason;
        this.closedBy = by;
        this.closedAt = at;
    }

    public String getCode() {
        return code;
    }

    public MaintenanceOrderKind getKind() {
        return kind;
    }

    public UUID getEquipmentId() {
        return equipmentId;
    }

    public @Nullable UUID getMaintenancePlanId() {
        return maintenancePlanId;
    }

    public @Nullable LocalDate getDueOn() {
        return dueOn;
    }

    public @Nullable MaintenanceDueReason getDueReason() {
        return dueReason;
    }

    public @Nullable LocalDate getPlannedOn() {
        return plannedOn;
    }

    public @Nullable BigDecimal getEstimatedHours() {
        return estimatedHours;
    }

    public String getDescription() {
        return description;
    }

    public MaintenanceOrderStatus getStatus() {
        return status;
    }

    public @Nullable LocalDate getDoneOn() {
        return doneOn;
    }

    public @Nullable String getWorkDone() {
        return workDone;
    }

    public @Nullable BigDecimal getLaborHours() {
        return laborHours;
    }

    public @Nullable String getCancelReason() {
        return cancelReason;
    }

    public @Nullable Instant getClosedAt() {
        return closedAt;
    }

    public @Nullable UUID getClosedBy() {
        return closedBy;
    }

    /** Kho lấy phụ tùng; trống khi phiếu chưa có danh sách phụ tùng. */
    public @Nullable UUID getPartsWarehouseId() {
        return partsWarehouseId;
    }

    void takePartsFrom(@Nullable UUID warehouseId) {
        this.partsWarehouseId = warehouseId;
    }

    /** Số chứng từ 242 hoặc ghi tăng của sửa chữa lớn, do kế toán lập; chỉ để tra cứu, không cộng vào chi phí. */
    public @Nullable String getCapitalDocNo() {
        return capitalDocNo;
    }

    void capitalizedBy(@Nullable String docNo) {
        this.capitalDocNo = docNo;
    }
}
