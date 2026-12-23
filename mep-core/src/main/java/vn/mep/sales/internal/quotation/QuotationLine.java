package vn.mep.sales.internal.quotation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;
import vn.mep.sales.internal.pricelist.SalesLinePricing;

/** Dòng báo giá, ánh xạ {@code sal.quotation_line}. */
@Entity
@Table(schema = "sal", name = "quotation_line")
@AuditTrail
public class QuotationLine extends TenantEntity implements DocumentLine {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "quotation_id", nullable = false, updatable = false)
    private Quotation quotation;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "uom_id", nullable = false)
    private UUID uomId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "base_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal baseQuantity;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;

    @Column(name = "discount_percent", nullable = false, precision = 9, scale = 4)
    private BigDecimal discountPercent;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "vat_category", nullable = false)
    private VatCategory vatCategory;

    @Column(name = "vat_rate", nullable = false, precision = 9, scale = 4)
    private BigDecimal vatRate;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    protected QuotationLine() {
        this.itemId = new UUID(0, 0);
        this.uomId = new UUID(0, 0);
        this.quantity = BigDecimal.ZERO;
        this.baseQuantity = BigDecimal.ZERO;
        this.unitPrice = BigDecimal.ZERO;
        this.discountPercent = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
        this.vatCategory = VatCategory.STANDARD;
        this.vatRate = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
    }

    QuotationLine(Quotation quotation, int lineNo, SalesLinePricing.Computed content) {
        this();
        this.quotation = Objects.requireNonNull(quotation, "quotation");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return Quotation.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return quotation.requireId();
    }

    void change(SalesLinePricing.Computed content) {
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.quantity = content.quantity();
        this.baseQuantity = content.baseQuantity();
        this.unitPrice = content.unitPrice();
        this.discountPercent = content.discountPercent();
        this.amount = content.amount();
        this.vatCategory = content.vatCategory();
        this.vatRate = content.vatRate();
        this.vatAmount = content.vatAmount();
    }

    /** Nội dung của dòng như lúc tính (để chép sang đơn bán và để băm). */
    public SalesLinePricing.Computed content() {
        return new SalesLinePricing.Computed(
                itemId,
                uomId,
                quantity,
                baseQuantity,
                unitPrice,
                discountPercent,
                amount,
                vatCategory,
                vatRate,
                vatAmount);
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getUomId() {
        return uomId;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getBaseQuantity() {
        return baseQuantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public BigDecimal getDiscountPercent() {
        return discountPercent;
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

    Map<String, @Nullable Object> contentForHash() {
        return content().forHash(lineNo);
    }
}
