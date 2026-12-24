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
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Người phụ thuộc của một nhân viên, ánh xạ {@code hr.dependent}: được giảm trừ đủ tháng từ {@code fromMonth} tới hết {@code toMonth}
 * (tháng ghi bằng ngày đầu tháng; trống là chưa hết). Phiếu lương giữ bản chụp số người, nên sửa hay xóa không đổi lương đã tính.
 */
@Entity
@Table(schema = "hr", name = "dependent")
@AuditTrail
public class Dependent extends TenantEntity {

    /** Nội dung khai; có mã số thuế hoặc số giấy tờ. */
    public record Content(
            String fullName,
            DependentRelationship relationship,
            @Nullable String taxCode,
            @Nullable String idNo,
            LocalDate fromMonth,
            @Nullable LocalDate toMonth) {}

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "full_name", nullable = false, length = 200)
    private String fullName;

    @Enumerated(EnumType.STRING)
    @Column(name = "relationship", nullable = false)
    private DependentRelationship relationship;

    @AuditRedacted
    @Column(name = "tax_code", length = 20)
    private @Nullable String taxCode;

    @AuditRedacted
    @Column(name = "id_no", length = 30)
    private @Nullable String idNo;

    @Column(name = "from_month", nullable = false)
    private LocalDate fromMonth;

    @Column(name = "to_month")
    private @Nullable LocalDate toMonth;

    /** Dành cho JPA. */
    protected Dependent() {
        this.employeeId = new UUID(0L, 0L);
        this.fullName = "";
        this.relationship = DependentRelationship.OTHER;
        this.fromMonth = LocalDate.EPOCH;
    }

    Dependent(UUID employeeId, Content content) {
        this.employeeId = Objects.requireNonNull(employeeId, "employeeId");
        this.fullName = content.fullName();
        this.relationship = content.relationship();
        this.taxCode = content.taxCode();
        this.idNo = content.idNo();
        this.fromMonth = content.fromMonth();
        this.toMonth = content.toMonth();
    }

    void change(Content content) {
        this.fullName = content.fullName();
        this.relationship = content.relationship();
        this.taxCode = content.taxCode();
        this.idNo = content.idNo();
        this.fromMonth = content.fromMonth();
        this.toMonth = content.toMonth();
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public Content content() {
        return new Content(fullName, relationship, taxCode, idNo, fromMonth, toMonth);
    }
}
