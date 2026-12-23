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

/**
 * Dòng hóa đơn bán, ánh xạ {@code sal.invoice_line}: một dòng giao hàng, số lượng theo đơn vị cơ sở, đơn giá và thành tiền sau chiết
 * khấu theo đơn bán, thuế suất ở ngày hóa đơn.
 */
@Entity
@Table(schema = "sal", name = "invoice_line")
@AuditTrail
public class SalesInvoiceLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng (đã tính đơn giá, thành tiền, thuế). */
    record Content(
            UUID deliveryLineId,
            UUID salesOrderLineId,
            UUID itemId,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount) {

        Content {
            Objects.requireNonNull(deliveryLineId, "deliveryLineId");
            Objects.requireNonNull(salesOrderLineId, "salesOrderLineId");
            Objects.requireNonNull(itemId, "itemId");
            quantity = Amounts.quantity(quantity);
            unitPrice = Amounts.unitPrice(unitPrice);
            amount = Amounts.vnd(amount);
            Objects.requireNonNull(vatCategory, "vatCategory");
            vatRate = Amounts.quantity(vatRate);
            vatAmount = Amounts.vnd(vatAmount);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invoice_id", nullable = false, updatable = false)
    private SalesInvoice invoice;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "delivery_line_id", nullable = false)
    private UUID deliveryLineId;

    @Column(name = "sales_order_line_id", nullable = false)
    private UUID salesOrderLineId;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "vat_category", nullable = false)
    private VatCategory vatCategory;

    @Column(name = "vat_rate", nullable = false, precision = 9, scale = 4)
    private BigDecimal vatRate;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    protected SalesInvoiceLine() {
        this.deliveryLineId = new UUID(0, 0);
        this.salesOrderLineId = new UUID(0, 0);
        this.itemId = new UUID(0, 0);
        this.quantity = BigDecimal.ZERO;
        this.unitPrice = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
        this.vatCategory = VatCategory.STANDARD;
        this.vatRate = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
    }

    SalesInvoiceLine(SalesInvoice invoice, int lineNo, Content content) {
        this();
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
        this.deliveryLineId = content.deliveryLineId();
        this.salesOrderLineId = content.salesOrderLineId();
        this.itemId = content.itemId();
        this.quantity = content.quantity();
        this.unitPrice = content.unitPrice();
        this.amount = content.amount();
        this.vatCategory = content.vatCategory();
        this.vatRate = content.vatRate();
        this.vatAmount = content.vatAmount();
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getDeliveryLineId() {
        return deliveryLineId;
    }

    public UUID getSalesOrderLineId() {
        return salesOrderLineId;
    }

    public UUID getItemId() {
        return itemId;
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

    Map<String, Object> contentForHash() {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("deliveryLineId", deliveryLineId);
        content.put("salesOrderLineId", salesOrderLineId);
        content.put("itemId", itemId);
        content.put("quantity", quantity);
        content.put("unitPrice", unitPrice);
        content.put("amount", amount);
        content.put("vatCategory", vatCategory.name());
        content.put("vatRate", vatRate);
        content.put("vatAmount", vatAmount);
        return content;
    }
}
