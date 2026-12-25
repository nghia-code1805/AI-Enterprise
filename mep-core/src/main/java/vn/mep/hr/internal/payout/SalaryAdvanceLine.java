package vn.mep.hr.internal.payout;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/** Số tạm ứng của một người, ánh xạ {@code hr.salary_advance_line}. Bản chụp tài khoản và bảng lương đã trừ ghi bằng JDBC. */
@Entity
@Table(schema = "hr", name = "salary_advance_line")
@AuditTrail
public class SalaryAdvanceLine extends TenantEntity implements DocumentLine {

    public record Content(
            UUID employeeId, BigDecimal amount, @Nullable String note) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "salary_advance_id", nullable = false, updatable = false)
    private SalaryAdvance advance;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @AuditRedacted
    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount = BigDecimal.ZERO;

    @Column(name = "note", length = 500)
    private @Nullable String note;

    @Column(name = "deducted_payroll_id", insertable = false, updatable = false)
    private @Nullable UUID deductedPayrollId;

    /** Dành cho JPA. */
    protected SalaryAdvanceLine() {
        this.employeeId = new UUID(0L, 0L);
    }

    SalaryAdvanceLine(SalaryAdvance advance, Content content) {
        this();
        this.advance = Objects.requireNonNull(advance, "advance");
        this.employeeId = content.employeeId();
        change(content);
    }

    final void change(Content content) {
        this.amount = Amounts.vnd(content.amount());
        this.note = content.note();
    }

    public Content content() {
        return new Content(employeeId, amount, note);
    }

    /** Bảng lương đã trừ khoản này. */
    public @Nullable UUID getDeductedPayrollId() {
        return deductedPayrollId;
    }

    @Override
    public String documentType() {
        return SalaryAdvance.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return advance.requireId();
    }
}
