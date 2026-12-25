package vn.mep.hr.internal.payroll;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/** Nhân sự đổi việc đóng bảo hiểm hoặc hoãn trừ tạm ứng của một người trong tháng, ánh xạ {@code hr.payroll_override} (TK-6). */
@Entity
@Table(schema = "hr", name = "payroll_override")
@AuditTrail
public class PayrollOverride extends TenantEntity implements DocumentLine {

    /**
     * @param contribute   có đóng bảo hiểm tháng này hay không, thay cho cách đếm ngày không hưởng lương; trống là theo cách đếm
     * @param deferAdvance chưa trừ tạm ứng của người này ở tháng này
     */
    public record Content(UUID employeeId, @Nullable Boolean contribute, boolean deferAdvance, String reason) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payroll_id", nullable = false, updatable = false)
    private Payroll payroll;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "contribute")
    private @Nullable Boolean contribute;

    @Column(name = "defer_advance", nullable = false)
    private boolean deferAdvance;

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
        this.deferAdvance = content.deferAdvance();
        this.reason = content.reason();
    }

    Content content() {
        return new Content(employeeId, contribute, deferAdvance, reason);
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
