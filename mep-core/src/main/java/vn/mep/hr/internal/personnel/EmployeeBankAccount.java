package vn.mep.hr.internal.personnel;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Tài khoản nhận lương, ánh xạ {@code hr.employee_bank_account} (ADR 0056): mỗi nhân viên tối đa một tài khoản đang dùng, đổi ngân hàng là
 * ngừng dùng tài khoản cũ rồi thêm tài khoản mới, hoặc sửa thẳng. {@code detailsChangedAt} chỉ đổi khi ngân hàng, số hoặc chủ tài khoản đổi.
 */
@Entity
@Table(schema = "hr", name = "employee_bank_account")
@AuditTrail
public class EmployeeBankAccount extends TenantEntity {

    /** Nơi nhận tiền. */
    public record Details(String bankName, String accountNo, String accountHolder) {}

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @AuditRedacted
    @Column(name = "bank_name", nullable = false, length = 200)
    private String bankName;

    @AuditRedacted
    @Column(name = "account_no", nullable = false, length = 50)
    private String accountNo;

    @AuditRedacted
    @Column(name = "account_holder", nullable = false, length = 200)
    private String accountHolder;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private EmployeeStatus status;

    @Column(name = "details_changed_at", nullable = false)
    private Instant detailsChangedAt;

    /** Dành cho JPA. */
    protected EmployeeBankAccount() {
        this.employeeId = new UUID(0L, 0L);
        this.bankName = "";
        this.accountNo = "";
        this.accountHolder = "";
        this.status = EmployeeStatus.ACTIVE;
        this.detailsChangedAt = Instant.EPOCH;
    }

    EmployeeBankAccount(UUID employeeId, Details details, Instant now) {
        this.employeeId = Objects.requireNonNull(employeeId, "employeeId");
        this.bankName = details.bankName();
        this.accountNo = details.accountNo();
        this.accountHolder = details.accountHolder();
        this.status = EmployeeStatus.ACTIVE;
        this.detailsChangedAt = Objects.requireNonNull(now, "now");
    }

    void change(Details details, EmployeeStatus newStatus, Instant now) {
        if (!details().equals(details)) {
            this.bankName = details.bankName();
            this.accountNo = details.accountNo();
            this.accountHolder = details.accountHolder();
            this.detailsChangedAt = now;
        }
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public Details details() {
        return new Details(bankName, accountNo, accountHolder);
    }

    public EmployeeStatus getStatus() {
        return status;
    }

    public Instant getDetailsChangedAt() {
        return detailsChangedAt;
    }
}
