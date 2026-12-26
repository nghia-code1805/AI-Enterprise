package vn.mep.sales.internal.invoice;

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
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;
import vn.mep.sales.events.SalesInvoiceIssued;

/** Dòng ghi tay của hóa đơn thu nhập khác, ánh xạ {@code sal.invoice_income_line} (ADR 0069). */
@Entity
@Table(schema = "sal", name = "invoice_income_line")
@AuditTrail
public class InvoiceIncomeLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng, đã tính thành tiền và thuế. */
    record Content(
            String description,
            String unit,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount,
            String accountCode) {

        Content {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(unit, "unit");
            quantity = Amounts.quantity(quantity);
            unitPrice = Amounts.unitPrice(unitPrice);
            amount = Amounts.vnd(amount);
            Objects.requireNonNull(vatCategory, "vatCategory");
            vatRate = Amounts.quantity(vatRate);
            vatAmount = Amounts.vnd(vatAmount);
            Objects.requireNonNull(accountCode, "accountCode");
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invoice_id", nullable = false, updatable = false)
    private SalesInvoice invoice;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "description", nullable = false, length = 500)
    private String description = "";

    @Column(name = "unit", nullable = false, length = 50)
    private String unit = "";

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity = BigDecimal.ZERO;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice = BigDecimal.ZERO;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "vat_category", nullable = false)
    private VatCategory vatCategory = VatCategory.STANDARD;

    @Column(name = "vat_rate", nullable = false, precision = 9, scale = 4)
    private BigDecimal vatRate = BigDecimal.ZERO;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount = BigDecimal.ZERO;

    @Column(name = "account_code", nullable = false, length = 20)
    private String accountCode = "";

    protected InvoiceIncomeLine() {}

    InvoiceIncomeLine(SalesInvoice invoice, int lineNo, Content content) {
        this.invoice = Objects.requireNonNull(invoice, "invoice");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return SalesInvoiceIssued.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return invoice.requireId();
    }

    void change(Content content) {
        this.description = content.description();
        this.unit = content.unit();
        this.quantity = content.quantity();
        this.unitPrice = content.unitPrice();
        this.amount = content.amount();
        this.vatCategory = content.vatCategory();
        this.vatRate = content.vatRate();
        this.vatAmount = content.vatAmount();
        this.accountCode = content.accountCode();
    }

    /** Khác một dòng của hóa đơn cũ ở nội dung in trên hóa đơn; số hiệu tài khoản không in nên không tính. */
    boolean printedDifferently(InvoiceIncomeLine other) {
        return !description.equals(other.description)
                || !unit.equals(other.unit)
                || quantity.compareTo(other.quantity) != 0
                || unitPrice.compareTo(other.unitPrice) != 0
                || vatCategory != other.vatCategory
                || vatRate.compareTo(other.vatRate) != 0;
    }

    Map<String, Object> contentForHash() {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("description", description);
        content.put("unit", unit);
        content.put("quantity", quantity);
        content.put("unitPrice", unitPrice);
        content.put("amount", amount);
        content.put("vatCategory", vatCategory.name());
        content.put("vatRate", vatRate);
        content.put("vatAmount", vatAmount);
        content.put("accountCode", accountCode);
        return content;
    }

    public int getLineNo() {
        return lineNo;
    }

    public String getDescription() {
        return description;
    }

    public String getUnit() {
        return unit;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public VatCategory getVatCategory() {
        return vatCategory;
    }

    public BigDecimal getVatRate() {
        return vatRate;
    }

    public BigDecimal getVatAmount() {
        return vatAmount;
    }

    public String getAccountCode() {
        return accountCode;
    }
}
