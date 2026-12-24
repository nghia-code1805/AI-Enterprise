package vn.mep.hr.internal.leave;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Phép năm của một nhân viên trong một năm, ánh xạ {@code hr.leave_entitlement}; nhân sự nhập số ngày được hưởng (Q-7). */
@Entity
@Table(schema = "hr", name = "leave_entitlement")
@AuditTrail
public class LeaveEntitlement extends TenantEntity {

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "leave_year", nullable = false, updatable = false)
    private int leaveYear;

    @Column(name = "entitled_days", nullable = false, precision = 19, scale = 4)
    private BigDecimal entitledDays = BigDecimal.ZERO;

    @Column(name = "opening_used_days", nullable = false, precision = 19, scale = 4)
    private BigDecimal openingUsedDays = BigDecimal.ZERO;

    @Column(name = "note")
    private @Nullable String note;

    /** Dành cho JPA. */
    protected LeaveEntitlement() {
        this.employeeId = new UUID(0L, 0L);
    }

    LeaveEntitlement(UUID employeeId, int leaveYear) {
        this.employeeId = employeeId;
        this.leaveYear = leaveYear;
    }

    void change(BigDecimal newEntitledDays, BigDecimal newOpeningUsedDays, @Nullable String newNote) {
        this.entitledDays = Amounts.quantity(newEntitledDays);
        this.openingUsedDays = Amounts.quantity(newOpeningUsedDays);
        this.note = newNote;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public int getLeaveYear() {
        return leaveYear;
    }

    public BigDecimal getEntitledDays() {
        return entitledDays;
    }

    /** Số ngày đã nghỉ trong năm trước khi dùng MEP. */
    public BigDecimal getOpeningUsedDays() {
        return openingUsedDays;
    }

    public @Nullable String getNote() {
        return note;
    }
}
