package vn.mep.hr.internal.payroll;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/** Nhân sự đổi việc đóng bảo hiểm của một người trong tháng, ánh xạ {@code hr.payroll_override} (TK-6). */
@Entity
@Table(schema = "hr", name = "payroll_override")
@AuditTrail
public class PayrollOverride extends TenantEntity implements DocumentLine {

    /** @param contribute có đóng bảo hiểm tháng này hay không, thay cho cách đếm ngày không hưởng lương */
    public record Content(UUID employeeId, boolean contribute, String reason) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payroll_id", nullable = false, updatable = false)
    private Payroll payroll;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "contribute", nullable = false)
    private boolean contribute;

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    /** Dành cho JPA. */
    protected PayrollOverride() {
        this.employeeId = new UUID(0L, 0L);
        this.reason = "";
    }

    PayrollOverride(Payroll payroll, Content content) {
        this();
        this.payroll = Objects.requireNonNull(payroll, "payroll");
        this.employeeId = content.employeeId();
        change(content);
    }

    final void change(Content content) {
        this.contribute = content.contribute();
        this.reason = content.reason();
    }

    Content content() {
        return new Content(employeeId, contribute, reason);
    }

    @Override
    public String documentType() {
        return Payroll.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return payroll.requireId();
    }
}
