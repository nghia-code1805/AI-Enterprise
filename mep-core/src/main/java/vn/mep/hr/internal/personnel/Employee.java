package vn.mep.hr.internal.personnel;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Nhân viên, ánh xạ {@code hr.employee} (ADR 0054). Mã không đổi sau khi tạo; GĐ 4 thêm cột vào chính bảng này. */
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

    /** Dành cho JPA. */
    protected Employee() {
        this.code = "";
        this.fullName = "";
        this.orgUnitId = new UUID(0L, 0L);
        this.status = EmployeeStatus.ACTIVE;
    }

    Employee(String code, String fullName, UUID orgUnitId) {
        this.code = Objects.requireNonNull(code, "code");
        this.fullName = Objects.requireNonNull(fullName, "fullName");
        this.orgUnitId = Objects.requireNonNull(orgUnitId, "orgUnitId");
        this.status = EmployeeStatus.ACTIVE;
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

    void update(String newFullName, UUID newOrgUnitId, EmployeeStatus newStatus) {
        this.fullName = Objects.requireNonNull(newFullName, "newFullName");
        this.orgUnitId = Objects.requireNonNull(newOrgUnitId, "newOrgUnitId");
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
