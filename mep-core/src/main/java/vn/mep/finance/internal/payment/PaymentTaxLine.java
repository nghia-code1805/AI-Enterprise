package vn.mep.finance.internal.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
import vn.mep.finance.events.SupplierPaymentMade;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/** Dòng của phiếu chi nộp thuế, ánh xạ {@code fin.payment_tax_line} (ADR 0071). Chỉ đổi qua {@link Payment#replaceTaxLines}. */
@Entity
@Table(schema = "fin", name = "payment_tax_line")
@AuditTrail
public class PaymentTaxLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng. */
    record Content(TaxType taxType, String accountCode, String period, BigDecimal amount) {

        Content {
            Objects.requireNonNull(taxType, "taxType");
            Objects.requireNonNull(accountCode, "accountCode");
            Objects.requireNonNull(period, "period");
            Objects.requireNonNull(amount, "amount");
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false, updatable = false)
    private Payment payment;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "tax_type", nullable = false)
    private TaxType taxType;

    @Column(name = "account_code", nullable = false, length = 20)
    private String accountCode;

    @Column(name = "period", nullable = false, length = 7)
    private String period;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA: Hibernate gán {@code payment} từ cột {@code payment_id} khi nạp. */
    protected PaymentTaxLine() {
        this.taxType = TaxType.OTHER;
        this.accountCode = "";
        this.period = "";
        this.amount = BigDecimal.ZERO;
    }

    PaymentTaxLine(Payment payment, int lineNo, Content content) {
        this();
        this.payment = Objects.requireNonNull(payment, "payment");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return SupplierPaymentMade.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return payment.requireId();
    }

    void change(Content content) {
        this.taxType = content.taxType();
        this.accountCode = content.accountCode();
        this.period = content.period();
        this.amount = Amounts.vnd(content.amount());
    }

    Content content() {
        return new Content(taxType, accountCode, period, amount);
    }

    public int getLineNo() {
        return lineNo;
    }

    public TaxType getTaxType() {
        return taxType;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public String getPeriod() {
        return period;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    /** Nội dung của dòng trong mã băm của phiếu. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("taxType", taxType.name());
        content.put("accountCode", accountCode);
        content.put("period", period);
        content.put("amount", amount);
        return content;
    }
}
