package vn.mep.hr.internal.timeclock;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Phân ca: ca của một nhân viên trong một khoảng ngày, ánh xạ {@code hr.shift_assignment}. */
@Entity
@Table(schema = "hr", name = "shift_assignment")
@AuditTrail
public class ShiftAssignment extends TenantEntity {

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "shift_id", nullable = false)
    private UUID shiftId;

    @Column(name = "from_date", nullable = false)
    private LocalDate fromDate;

    @Column(name = "to_date")
    private @Nullable LocalDate toDate;

    /** Dành cho JPA. */
    protected ShiftAssignment() {
        this.employeeId = new UUID(0L, 0L);
        this.shiftId = new UUID(0L, 0L);
        this.fromDate = LocalDate.EPOCH;
    }

    ShiftAssignment(UUID employeeId, UUID shiftId, LocalDate fromDate, @Nullable LocalDate toDate) {
        this.employeeId = employeeId;
        this.shiftId = shiftId;
        this.fromDate = fromDate;
        this.toDate = toDate;
    }

    void change(UUID shift, LocalDate from, @Nullable LocalDate to) {
        this.shiftId = shift;
        this.fromDate = from;
        this.toDate = to;
    }

    /** Dòng này phủ {@code date}. */
    boolean covers(LocalDate date) {
        return !date.isBefore(fromDate) && (toDate == null || !date.isAfter(toDate));
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public UUID getShiftId() {
        return shiftId;
    }

    public LocalDate getFromDate() {
        return fromDate;
    }

    public @Nullable LocalDate getToDate() {
        return toDate;
    }
}
