package vn.mep.hr.internal.pin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** PIN ở trạm của một nhân viên, ánh xạ {@code hr.employee_pin}. Số lần sai đếm bằng SQL ở {@link WorkerPins}, không vào nhật ký. */
@Entity
@Table(schema = "hr", name = "employee_pin")
@AuditTrail
class EmployeePin extends TenantEntity {

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId = new UUID(0, 0);

    @AuditRedacted
    @Column(name = "pin_hash", nullable = false, length = 100)
    private String pinHash = "";

    @Column(name = "change_required", nullable = false)
    private boolean changeRequired;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "locked_until")
    private @Nullable Instant lockedUntil;

    protected EmployeePin() {}

    EmployeePin(UUID employeeId) {
        this.employeeId = employeeId;
    }

    /** Đặt PIN mới và mở khóa. */
    void set(String hash, boolean mustChange) {
        this.pinHash = hash;
        this.changeRequired = mustChange;
        this.failedAttempts = 0;
        this.lockedUntil = null;
    }

    String getPinHash() {
        return pinHash;
    }

    @Override
    public String toString() {
        return "EmployeePin[" + employeeId + "]";
    }
}
