package vn.mep.hr.internal.payout;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.payout.PayeeAccounts.PayeeAccount;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Một người của {@link SalaryPayout}, ánh xạ {@code hr.salary_payout_line}: số thực nhận và bản chụp tài khoản lúc lập. */
@Entity
@Table(schema = "hr", name = "salary_payout_line")
@AuditTrail
public class SalaryPayoutLine extends TenantEntity {

    /** Tình trạng của dòng; chỉ {@code ACTIVE} giữ chỗ của người đó trên bảng lương. */
    public enum PayoutLineStatus {
        ACTIVE,
        CANCELLED,
        /** Ngân hàng trả lại tiền: lập đợt chi khác cho người này. */
        RETURNED
    }

    /** @param account trống khi trả tiền mặt */
    record Content(
            UUID employeeId, BigDecimal amount, @Nullable PayeeAccount account) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "salary_payout_id", nullable = false, updatable = false)
    private SalaryPayout payout;

    @Column(name = "payroll_id", nullable = false, updatable = false)
    private UUID payrollId;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId;

    @AuditRedacted
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal amount = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private PayoutLineStatus status = PayoutLineStatus.ACTIVE;

    @Column(name = "bank_account_id", updatable = false)
    private @Nullable UUID bankAccountId;

    @AuditRedacted
    @Column(name = "bank_name", updatable = false, length = 200)
    private @Nullable String bankName;

    @AuditRedacted
    @Column(name = "account_no", updatable = false, length = 50)
    private @Nullable String accountNo;

    @AuditRedacted
    @Column(name = "account_holder", updatable = false, length = 200)
    private @Nullable String accountHolder;

    @Column(name = "account_changed_at", updatable = false)
    private @Nullable Instant accountChangedAt;

    @Column(name = "returned_on")
    private @Nullable LocalDate returnedOn;

    @Column(name = "return_reason", length = 500)
    private @Nullable String returnReason;

    @Column(name = "awaits_receipt", nullable = false)
    private boolean awaitsReceipt;

    @Column(name = "return_doc_id", insertable = false, updatable = false)
    private @Nullable UUID returnDocId;

    /** Dành cho JPA. */
    protected SalaryPayoutLine() {
        this.payrollId = new UUID(0L, 0L);
        this.employeeId = new UUID(0L, 0L);
    }

    SalaryPayoutLine(SalaryPayout payout, int lineNo, Content content) {
        this.payout = Objects.requireNonNull(payout, "payout");
        this.payrollId = payout.getPayrollId();
        this.lineNo = lineNo;
        this.employeeId = content.employeeId();
        this.amount = Amounts.vnd(content.amount());
        PayeeAccount account = content.account();
        if (account != null) {
            this.bankAccountId = account.id();
            this.bankName = account.bankName();
            this.accountNo = account.accountNo();
            this.accountHolder = account.accountHolder();
            this.accountChangedAt = account.changedAt();
        }
    }

    void cancel() {
        this.status = PayoutLineStatus.CANCELLED;
    }

    void markReturned(LocalDate on, String reason) {
        this.status = PayoutLineStatus.RETURNED;
        this.returnedOn = on;
        this.returnReason = reason;
        this.awaitsReceipt = true;
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public PayoutLineStatus getStatus() {
        return status;
    }

    public @Nullable String getBankName() {
        return bankName;
    }

    public @Nullable String getAccountNo() {
        return accountNo;
    }

    public @Nullable String getAccountHolder() {
        return accountHolder;
    }

    public @Nullable LocalDate getReturnedOn() {
        return returnedOn;
    }

    public @Nullable String getReturnReason() {
        return returnReason;
    }

    /** Tiền trả lại được ghi nhận bằng phiếu thu hoàn lương (ADR 0067); sai khi cả phiếu chi bị đảo, và ở dòng có từ trước. */
    public boolean isAwaitsReceipt() {
        return awaitsReceipt;
    }

    /** Phiếu thu hoàn lương đang giữ dòng này, hoặc phiếu chi đảo. */
    public @Nullable UUID getReturnDocId() {
        return returnDocId;
    }
}
