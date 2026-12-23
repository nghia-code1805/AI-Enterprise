package vn.mep.sales.internal.order;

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
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;
import vn.mep.sales.internal.pricelist.SalesLinePricing;

/**
 * Dòng đơn bán, ánh xạ {@code sal.sales_order_line}. Số đang giữ, đã giao, đã lập hóa đơn ({@code reserved_quantity},
 * {@code delivered_quantity}, {@code invoiced_quantity}, đơn vị cơ sở) không ghi qua thực thể này ({@code updatable = false}):
 * duyệt, đóng đơn và nguồn phiếu kho ghi bằng JDBC dưới khóa của đơn bán, đọc lại cũng bằng JDBC; sửa qua JPA thì listener của
 * khung ghi dòng {@code EDIT} vào lịch sử của đơn đã duyệt.
 */
@Entity
@Table(schema = "sal", name = "sales_order_line")
@AuditTrail
public class SalesOrderLine extends TenantEntity implements DocumentLine {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sales_order_id", nullable = false, updatable = false)
    private SalesOrder salesOrder;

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

    @Column(name = "reserved_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal reservedQuantity;

    @Column(name = "delivered_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal deliveredQuantity;

    @Column(name = "invoiced_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal invoicedQuantity;

    protected SalesOrderLine() {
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
        this.reservedQuantity = BigDecimal.ZERO;
        this.deliveredQuantity = BigDecimal.ZERO;
        this.invoicedQuantity = BigDecimal.ZERO;
    }

    SalesOrderLine(SalesOrder salesOrder, int lineNo, SalesLinePricing.Computed content) {
        this();
        this.salesOrder = Objects.requireNonNull(salesOrder, "salesOrder");
        this.lineNo = lineNo;
        this.reservedQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.deliveredQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.invoicedQuantity = Amounts.quantity(BigDecimal.ZERO);
        change(content);
    }

    @Override
    public String documentType() {
        return SalesOrder.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return salesOrder.requireId();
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

    SalesLinePricing.Computed content() {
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

    /** Số đang giữ lúc nạp (có thể cũ nếu vừa ghi bằng JDBC trong cùng transaction). */
    public BigDecimal getReservedQuantity() {
        return reservedQuantity;
    }

    public BigDecimal getDeliveredQuantity() {
        return deliveredQuantity;
    }

    public BigDecimal getInvoicedQuantity() {
        return invoicedQuantity;
    }

    Map<String, @Nullable Object> contentForHash() {
        return content().forHash(lineNo);
    }
}
