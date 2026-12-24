package vn.mep.hr.internal.personnel;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dữ liệu cá nhân của một nhân viên, ánh xạ {@code hr.employee_private} (ADR 0056). Tách khỏi {@link Employee} vì có quyền đọc riêng;
 * nhật ký thay đổi chỉ ghi trường nào đã đổi, không ghi giá trị.
 */
@Entity
@Table(schema = "hr", name = "employee_private")
@AuditTrail
public class EmployeePrivate extends TenantEntity {

    /** Nội dung khai; mọi trường tùy chọn. */
    public record Content(
            @Nullable LocalDate birthDate,
            @Nullable String idNo,
            @Nullable LocalDate idIssuedOn,
            @Nullable String idIssuedAt,
            @Nullable String taxCode,
            @Nullable String socialInsuranceNo,
            @Nullable String address,
            @Nullable String phone) {}

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @AuditRedacted
    @Column(name = "birth_date")
    private @Nullable LocalDate birthDate;

    @AuditRedacted
    @Column(name = "id_no", length = 30)
    private @Nullable String idNo;

    @AuditRedacted
    @Column(name = "id_issued_on")
    private @Nullable LocalDate idIssuedOn;

    @AuditRedacted
    @Column(name = "id_issued_at", length = 200)
    private @Nullable String idIssuedAt;

    @AuditRedacted
    @Column(name = "tax_code", length = 20)
    private @Nullable String taxCode;

    @AuditRedacted
    @Column(name = "social_insurance_no", length = 20)
    private @Nullable String socialInsuranceNo;

    @AuditRedacted
    @Column(name = "address", length = 500)
    private @Nullable String address;

    @AuditRedacted
    @Column(name = "phone", length = 30)
    private @Nullable String phone;

    /** Dành cho JPA. */
    protected EmployeePrivate() {
        this.employeeId = new UUID(0L, 0L);
    }

    EmployeePrivate(UUID employeeId, Content content) {
        this.employeeId = Objects.requireNonNull(employeeId, "employeeId");
        change(content);
    }

    final void change(Content content) {
        this.birthDate = content.birthDate();
        this.idNo = content.idNo();
        this.idIssuedOn = content.idIssuedOn();
        this.idIssuedAt = content.idIssuedAt();
        this.taxCode = content.taxCode();
        this.socialInsuranceNo = content.socialInsuranceNo();
        this.address = content.address();
        this.phone = content.phone();
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public Content content() {
        return new Content(birthDate, idNo, idIssuedOn, idIssuedAt, taxCode, socialInsuranceNo, address, phone);
    }
}
