package vn.mep.purchasing.internal.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng đơn mua, ánh xạ {@code pur.purchase_order_line}. Số đã nhận và số không đạt ({@code received_quantity},
 * {@code rejected_quantity}, đơn vị cơ sở) không ghi qua thực thể này ({@code updatable = false}): nguồn phiếu kho cộng trừ bằng
 * JDBC dưới khóa của đơn mua, đọc lại cũng bằng JDBC.
 */
@Entity
@Table(schema = "pur", name = "purchase_order_line")
@AuditTrail
public class PurchaseOrderLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng (đã tính thành tiền và thuế). */
    record Content(
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            BigDecimal unitPrice,
            BigDecimal discountAmount,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount,
            @Nullable LocalDate expectedDate) {

        Content {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            quantity = Amounts.quantity(quantity);
            baseQuantity = Amounts.quantity(baseQuantity);
            unitPrice = Amounts.unitPrice(unitPrice);
            discountAmount = Amounts.vnd(discountAmount);
            amount = Amounts.vnd(amount);
            Objects.requireNonNull(vatCategory, "vatCategory");
            vatRate = Amounts.quantity(vatRate);
            vatAmount = Amounts.vnd(vatAmount);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_order_id", nullable = false, updatable = false)
    private PurchaseOrder purchaseOrder;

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

    @Column(name = "discount_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal discountAmount;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "vat_category", nullable = false)
    private VatCategory vatCategory;

    @Column(name = "vat_rate", nullable = false, precision = 9, scale = 4)
    private BigDecimal vatRate;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    /** Ngày nhận hàng dự kiến; trống thì MRP coi như hàng về ngay. */
    @Column(name = "expected_date")
    private @Nullable LocalDate expectedDate;

    @Column(name = "received_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal receivedQuantity;

    @Column(name = "rejected_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal rejectedQuantity;

    protected PurchaseOrderLine() {
        this.itemId = new UUID(0, 0);
        this.uomId = new UUID(0, 0);
        this.quantity = BigDecimal.ZERO;
        this.baseQuantity = BigDecimal.ZERO;
        this.unitPrice = BigDecimal.ZERO;
        this.discountAmount = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
        this.vatCategory = VatCategory.STANDARD;
        this.vatRate = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.receivedQuantity = BigDecimal.ZERO;
        this.rejectedQuantity = BigDecimal.ZERO;
    }

    PurchaseOrderLine(PurchaseOrder purchaseOrder, int lineNo, Content content) {
        this();
        this.purchaseOrder = Objects.requireNonNull(purchaseOrder, "purchaseOrder");
        this.lineNo = lineNo;
        this.receivedQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.rejectedQuantity = Amounts.quantity(BigDecimal.ZERO);
        change(content);
    }

    @Override
    public String documentType() {
        return PurchaseOrder.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return purchaseOrder.requireId();
    }

    void change(Content content) {
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.quantity = content.quantity();
        this.baseQuantity = content.baseQuantity();
        this.unitPrice = content.unitPrice();
        this.discountAmount = content.discountAmount();
        this.amount = content.amount();
        this.vatCategory = content.vatCategory();
        this.vatRate = content.vatRate();
        this.vatAmount = content.vatAmount();
        this.expectedDate = content.expectedDate();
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

    public BigDecimal getDiscountAmount() {
        return discountAmount;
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

    public @Nullable LocalDate getExpectedDate() {
        return expectedDate;
    }

    /** Số đã nhận lúc nạp (có thể cũ nếu nguồn phiếu kho vừa cộng trong cùng transaction; đọc mới bằng JDBC). */
    public BigDecimal getReceivedQuantity() {
        return receivedQuantity;
    }

    public BigDecimal getRejectedQuantity() {
        return rejectedQuantity;
    }

    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("itemId", itemId);
        content.put("uomId", uomId);
        content.put("quantity", quantity);
        content.put("baseQuantity", baseQuantity);
        content.put("unitPrice", unitPrice);
        content.put("discountAmount", discountAmount);
        content.put("amount", amount);
        content.put("vatCategory", vatCategory.name());
        content.put("vatRate", vatRate);
        content.put("vatAmount", vatAmount);
        content.put("expectedDate", expectedDate);
        return content;
    }
}
