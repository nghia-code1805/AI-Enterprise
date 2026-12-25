package vn.mep.hr.internal.payout;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.PayMethod;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Đợt chi lương của một bảng lương, ánh xạ {@code hr.salary_payout} (ADR 0059); không phải chứng từ. Người, số tiền, tài khoản cố định từ lúc lập: sai
 * thì hủy rồi lập lại. {@code CLAIMED}, {@code PAID} do {@link SalaryPayables} ghi khi phiếu chi được trình, được duyệt.
 */
@Entity
@Table(schema = "hr", name = "salary_payout")
@AuditTrail
public class SalaryPayout extends TenantEntity {

    /** Tình trạng của đợt chi. */
    public enum PayoutStatus {
        OPEN,
        /** Một phiếu chi đang chờ duyệt giữ đợt này. */
        CLAIMED,
        PAID,
        CANCELLED
    }

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private UUID orgUnitId;

    @Column(name = "payroll_id", nullable = false, updatable = false)
    private UUID payrollId;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, updatable = false)
    private PayMethod method = PayMethod.BANK;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private PayoutStatus status = PayoutStatus.OPEN;

    @Column(name = "headcount", nullable = false, updatable = false)
    private int headcount;

    @Column(name = "total", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal total = BigDecimal.ZERO;

    @Column(name = "note")
    private @Nullable String note;

    @Column(name = "payment_id", insertable = false, updatable = false)
    private @Nullable UUID paymentId;

    @Column(name = "paid_on", insertable = false, updatable = false)
    private @Nullable LocalDate paidOn;

    @OneToMany(mappedBy = "payout", cascade = CascadeType.ALL)
    private List<SalaryPayoutLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected SalaryPayout() {
        this.orgUnitId = new UUID(0L, 0L);
        this.payrollId = new UUID(0L, 0L);
    }

    SalaryPayout(
            UUID orgUnitId,
            UUID payrollId,
            PayMethod method,
            @Nullable String note,
            List<SalaryPayoutLine.Content> contents) {
        this.orgUnitId = orgUnitId;
        this.payrollId = payrollId;
        this.method = method;
        this.note = note;
        contents.forEach(content -> lines.add(new SalaryPayoutLine(this, lines.size() + 1, content)));
        this.headcount = lines.size();
        this.total = contents.stream().map(SalaryPayoutLine.Content::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    void cancel() {
        this.status = PayoutStatus.CANCELLED;
        lines.forEach(SalaryPayoutLine::cancel);
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public UUID getPayrollId() {
        return payrollId;
    }

    public PayMethod getMethod() {
        return method;
    }

    public PayoutStatus getStatus() {
        return status;
    }

    public int getHeadcount() {
        return headcount;
    }

    public BigDecimal getTotal() {
        return total;
    }

    public @Nullable String getNote() {
        return note;
    }

    public @Nullable UUID getPaymentId() {
        return paymentId;
    }

    public @Nullable LocalDate getPaidOn() {
        return paidOn;
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<SalaryPayoutLine> sortedLines() {
        return lines.stream()
                .sorted(Comparator.comparingInt(SalaryPayoutLine::getLineNo))
                .toList();
    }
}
