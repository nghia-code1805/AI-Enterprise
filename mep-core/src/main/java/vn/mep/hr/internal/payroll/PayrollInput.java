package vn.mep.hr.internal.payroll;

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

/** Số nhập tay của một người cho một khoản lương trong tháng, ánh xạ {@code hr.payroll_input}. */
@Entity
@Table(schema = "hr", name = "payroll_input")
@AuditTrail
public class PayrollInput extends TenantEntity implements DocumentLine {

    /** @param componentCode mã khoản lương loại {@code INPUT}, hoặc {@code ADJUSTMENT} (âm là truy thu) */
    public record Content(
            UUID employeeId,
            String componentCode,
            BigDecimal amount,
            @Nullable String note) {

        Key key() {
            return new Key(employeeId, componentCode);
        }
    }

    record Key(UUID employeeId, String componentCode) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payroll_id", nullable = false, updatable = false)
    private Payroll payroll;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @Column(name = "component_code", nullable = false, updatable = false, length = 40)
    private String componentCode;

    @AuditRedacted
    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "note", length = 500)
    private @Nullable String note;

    /** Dành cho JPA. */
    protected PayrollInput() {
        this.employeeId = new UUID(0L, 0L);
        this.componentCode = "";
        this.amount = BigDecimal.ONE;
    }

    PayrollInput(Payroll payroll, Content content) {
        this();
        this.payroll = Objects.requireNonNull(payroll, "payroll");
        this.employeeId = content.employeeId();
        this.componentCode = content.componentCode();
        change(content);
    }

    final void change(Content content) {
        this.amount = Amounts.vnd(content.amount());
        this.note = content.note();
    }

    Content content() {
        return new Content(employeeId, componentCode, amount, note);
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
