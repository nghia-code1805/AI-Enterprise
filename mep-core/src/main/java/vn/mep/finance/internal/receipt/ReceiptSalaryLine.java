package vn.mep.finance.internal.receipt;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.finance.events.CustomerPaymentReceived;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/** Một khoản lương bị trả lại trên phiếu thu hoàn lương, ánh xạ {@code fin.receipt_salary_line} (ADR 0067). Số tiền là thực nhận của một người. */
@Entity
@Table(schema = "fin", name = "receipt_salary_line")
@AuditTrail
public class ReceiptSalaryLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng, chép từ {@code hr} lúc lập phiếu. */
    record Content(
            UUID payoutLineId, String payrollNo, @Nullable String accountSuffix, BigDecimal amount) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receipt_id", nullable = false, updatable = false)
    private Receipt receipt;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "payout_line_id", nullable = false)
    private UUID payoutLineId;

    @Column(name = "payroll_no", nullable = false, length = 30)
    private String payrollNo;

    @Column(name = "account_suffix", length = 4)
    private @Nullable String accountSuffix;

    @AuditRedacted
    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA: Hibernate gán {@code receipt} từ cột {@code receipt_id} khi nạp. */
    protected ReceiptSalaryLine() {
        this.payoutLineId = new UUID(0, 0);
        this.payrollNo = "";
        this.amount = BigDecimal.ZERO;
    }

    ReceiptSalaryLine(Receipt receipt, int lineNo, Content content) {
        this.receipt = Objects.requireNonNull(receipt, "receipt");
        this.lineNo = lineNo;
        this.payoutLineId = content.payoutLineId();
        this.payrollNo = content.payrollNo();
        this.accountSuffix = content.accountSuffix();
        this.amount = Amounts.vnd(content.amount());
    }

    @Override
    public String documentType() {
        return CustomerPaymentReceived.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return receipt.requireId();
    }

    void change(Content content) {
        this.payoutLineId = content.payoutLineId();
        this.payrollNo = content.payrollNo();
        this.accountSuffix = content.accountSuffix();
        this.amount = Amounts.vnd(content.amount());
    }

    Content content() {
        return new Content(payoutLineId, payrollNo, accountSuffix, amount);
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getPayoutLineId() {
        return payoutLineId;
    }

    public String getPayrollNo() {
        return payrollNo;
    }

    public @Nullable String getAccountSuffix() {
        return accountSuffix;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    /** Nội dung của dòng trong mã băm của phiếu. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("payoutLineId", payoutLineId);
        content.put("payrollNo", payrollNo);
        content.put("accountSuffix", accountSuffix);
        content.put("amount", amount);
        return content;
    }
}
