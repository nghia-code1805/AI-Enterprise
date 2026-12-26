package vn.mep.manufacturing.internal.station;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.manufacturing.MachineAvailability.Machine;
import vn.mep.manufacturing.internal.workcenter.CenterCalendar.WorkedShift;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Một việc công nhân làm ở trạm (XU-3), ánh xạ {@code mfg.station_entry}; giờ theo máy chủ, bỏ phần giây. */
@Entity
@Table(schema = "mfg", name = "station_entry")
@AuditTrail
public class StationEntry extends TenantEntity {

    @Column(name = "station_id", nullable = false, updatable = false)
    private UUID stationId = new UUID(0, 0);

    @Column(name = "work_center_id", nullable = false, updatable = false)
    private UUID workCenterId = new UUID(0, 0);

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId = new UUID(0, 0);

    @Column(name = "production_order_operation_id", nullable = false, updatable = false)
    private UUID operationId = new UUID(0, 0);

    @Column(name = "equipment_id", updatable = false)
    private @Nullable UUID equipmentId;

    @Column(name = "equipment_code", updatable = false, length = 50)
    private @Nullable String equipmentCode;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt = Instant.EPOCH;

    @Column(name = "finished_at")
    private @Nullable Instant finishedAt;

    @Column(name = "work_date", nullable = false)
    private LocalDate workDate = LocalDate.EPOCH;

    @Column(name = "shift_id", nullable = false)
    private UUID shiftId = new UUID(0, 0);

    @Column(name = "shift_code", nullable = false, length = 20)
    private String shiftCode = "";

    @Column(name = "good_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal goodQuantity = Amounts.quantity(BigDecimal.ZERO);

    @Column(name = "rejected_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal rejectedQuantity = Amounts.quantity(BigDecimal.ZERO);

    protected StationEntry() {}

    StationEntry(
            Station station,
            UUID employeeId,
            UUID operationId,
            @Nullable Machine machine,
            Instant startedAt,
            WorkedShift shift) {
        this.stationId = station.requireId();
        this.workCenterId = station.getWorkCenterId();
        this.employeeId = employeeId;
        this.operationId = operationId;
        this.equipmentId = machine == null ? null : machine.id();
        this.equipmentCode = machine == null ? null : machine.code();
        this.startedAt = startedAt;
        this.workDate = shift.date();
        this.shiftId = shift.shift().id();
        this.shiftCode = shift.shift().code();
    }

    void finish(Instant at, BigDecimal good, BigDecimal rejected) {
        // Đồng hồ máy chủ có thể bị chỉnh lùi giữa hai lần bấm.
        this.finishedAt = at.isBefore(startedAt) ? startedAt : at;
        count(good, rejected);
    }

    final void count(BigDecimal good, BigDecimal rejected) {
        this.goodQuantity = Amounts.quantity(good);
        this.rejectedQuantity = Amounts.quantity(rejected);
    }

    public UUID getStationId() {
        return stationId;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public UUID getOperationId() {
        return operationId;
    }

    public @Nullable UUID getEquipmentId() {
        return equipmentId;
    }

    public @Nullable String getEquipmentCode() {
        return equipmentCode;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public @Nullable Instant getFinishedAt() {
        return finishedAt;
    }

    public LocalDate getWorkDate() {
        return workDate;
    }

    public String getShiftCode() {
        return shiftCode;
    }

    public BigDecimal getGoodQuantity() {
        return goodQuantity;
    }

    public BigDecimal getRejectedQuantity() {
        return rejectedQuantity;
    }
}
