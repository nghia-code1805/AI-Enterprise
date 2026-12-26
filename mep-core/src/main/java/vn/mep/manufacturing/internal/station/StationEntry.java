package vn.mep.manufacturing.internal.station;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Stream;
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

    @Column(name = "station_id", updatable = false)
    private @Nullable UUID stationId;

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

    @Column(name = "worker_started_at")
    private @Nullable Instant workerStartedAt;

    @Column(name = "worker_finished_at")
    private @Nullable Instant workerFinishedAt;

    @Column(name = "worker_good_quantity", precision = 19, scale = 4)
    private @Nullable BigDecimal workerGoodQuantity;

    @Column(name = "worker_rejected_quantity", precision = 19, scale = 4)
    private @Nullable BigDecimal workerRejectedQuantity;

    @Column(name = "change_reason", length = 500)
    private @Nullable String changeReason;

    @Column(name = "editors", nullable = false, columnDefinition = "uuid[]")
    private UUID[] editors = new UUID[0];

    @Column(name = "voided_at")
    private @Nullable Instant voidedAt;

    /** Chỉ đọc: {@code StationEntryLinks} ghi bằng JDBC, để lần lưu dòng này không đè mất mối nối vừa đổi. */
    @Column(name = "operation_report_id", insertable = false, updatable = false)
    private @Nullable UUID operationReportId;

    /** Giờ và số lượng của một dòng do quản đốc nhập. */
    record Content(Instant startedAt, Instant finishedAt, BigDecimal good, BigDecimal rejected) {}

    protected StationEntry() {}

    /** Dòng quản đốc bổ sung khi trạm hỏng. */
    StationEntry(
            UUID workCenterId,
            UUID employeeId,
            UUID operationId,
            @Nullable Machine machine,
            Content content,
            WorkedShift shift,
            UUID editor,
            String reason) {
        this.workCenterId = workCenterId;
        this.employeeId = employeeId;
        this.operationId = operationId;
        this.equipmentId = machine == null ? null : machine.id();
        this.equipmentCode = machine == null ? null : machine.code();
        fill(content, shift);
        edited(editor, reason);
    }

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

    /** Quản đốc sửa; số công nhân đã bấm chép lại ở lần sửa đầu tiên. */
    void correct(Content content, WorkedShift shift, UUID editor, String reason) {
        if (stationId != null && workerStartedAt == null) {
            this.workerStartedAt = startedAt;
            this.workerFinishedAt = finishedAt;
            this.workerGoodQuantity = goodQuantity;
            this.workerRejectedQuantity = rejectedQuantity;
        }
        fill(content, shift);
        edited(editor, reason);
    }

    void voidBy(UUID editor, String reason, Instant at) {
        this.voidedAt = at;
        edited(editor, reason);
    }

    /** Giờ đã sửa đưa dòng sang ca khác; mối nối trong database do {@code StationEntryLinks} gỡ. */
    void leaveReport() {
        this.operationReportId = null;
    }

    private void fill(Content content, WorkedShift shift) {
        this.startedAt = content.startedAt();
        this.finishedAt = content.finishedAt();
        this.workDate = shift.date();
        this.shiftId = shift.shift().id();
        this.shiftCode = shift.shift().code();
        count(content.good(), content.rejected());
    }

    private void edited(UUID editor, String reason) {
        this.changeReason = reason;
        this.editors = Stream.concat(
                        Arrays.stream(editors).filter(earlier -> !earlier.equals(editor)), Stream.of(editor))
                .toArray(UUID[]::new);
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

    /** Trống là dòng quản đốc bổ sung. */
    public @Nullable UUID getStationId() {
        return stationId;
    }

    public UUID getWorkCenterId() {
        return workCenterId;
    }

    public UUID getShiftId() {
        return shiftId;
    }

    /** Số công nhân đã bấm; trống khi quản đốc chưa sửa dòng này. */
    public @Nullable Instant getWorkerStartedAt() {
        return workerStartedAt;
    }

    public @Nullable Instant getWorkerFinishedAt() {
        return workerFinishedAt;
    }

    public @Nullable BigDecimal getWorkerGoodQuantity() {
        return workerGoodQuantity;
    }

    public @Nullable BigDecimal getWorkerRejectedQuantity() {
        return workerRejectedQuantity;
    }

    /** Trống khi chưa ai sửa, bổ sung hay loại. */
    public @Nullable String getChangeReason() {
        return changeReason;
    }

    /** Người sửa, bổ sung hoặc loại sau cùng. */
    public @Nullable UUID getChangedBy() {
        return editors.length == 0 ? null : editors[editors.length - 1];
    }

    public boolean isVoided() {
        return voidedAt != null;
    }

    public @Nullable UUID getOperationReportId() {
        return operationReportId;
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
