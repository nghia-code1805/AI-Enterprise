package vn.mep.hr.internal.personnel;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Nhân viên, ánh xạ {@code hr.employee} (ADR 0054). Mã không đổi sau khi tạo. Chỉ giữ những gì phân hệ khác cần; giấy tờ cá nhân ở
 * {@link EmployeePrivate}, tài khoản nhận lương ở {@link EmployeeBankAccount}, lương ở hợp đồng (ADR 0056).
 */
@Entity
@Table(schema = "hr", name = "employee")
@AuditTrail
public class Employee extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "full_name", nullable = false, length = 200)
    private String fullName;

    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private EmployeeStatus status;

    @Column(name = "hire_date")
    private @Nullable LocalDate hireDate;

    @Column(name = "leave_date")
    private @Nullable LocalDate leaveDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "cost_group")
    private @Nullable CostGroup costGroup;

    /** Phần phục vụ tính lương; trống được khi chưa tính lương cho người này. */
    public record Employment(
            @Nullable LocalDate hireDate,
            @Nullable LocalDate leaveDate,
            @Nullable CostGroup costGroup) {

        /** Chưa khai gì. */
        public static final Employment NONE = new Employment(null, null, null);
    }

    /** Dành cho JPA. */
    protected Employee() {
        this.code = "";
        this.fullName = "";
        this.orgUnitId = new UUID(0L, 0L);
        this.status = EmployeeStatus.ACTIVE;
    }

    Employee(String code, String fullName, UUID orgUnitId, Employment employment) {
        this.code = Objects.requireNonNull(code, "code");
        this.fullName = Objects.requireNonNull(fullName, "fullName");
        this.orgUnitId = Objects.requireNonNull(orgUnitId, "orgUnitId");
        this.status = EmployeeStatus.ACTIVE;
        setEmployment(employment);
    }

    public String getCode() {
        return code;
    }

    public String getFullName() {
        return fullName;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public EmployeeStatus getStatus() {
        return status;
    }

    /** Ngày vào làm. */
    public @Nullable LocalDate getHireDate() {
        return hireDate;
    }

    /** Ngày làm việc cuối cùng; hợp đồng không tính lương sau ngày này. */
    public @Nullable LocalDate getLeaveDate() {
        return leaveDate;
    }

    public @Nullable CostGroup getCostGroup() {
        return costGroup;
    }

    private void setEmployment(Employment employment) {
        this.hireDate = employment.hireDate();
        this.leaveDate = employment.leaveDate();
        this.costGroup = employment.costGroup();
    }

    void update(String newFullName, UUID newOrgUnitId, EmployeeStatus newStatus, Employment employment) {
        this.fullName = Objects.requireNonNull(newFullName, "newFullName");
        this.orgUnitId = Objects.requireNonNull(newOrgUnitId, "newOrgUnitId");
        this.status = Objects.requireNonNull(newStatus, "newStatus");
        setEmployment(employment);
    }
}
