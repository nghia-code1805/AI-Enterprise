package vn.mep.purchasing.internal.supplierinvoice;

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
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;
import vn.mep.purchasing.events.SupplierInvoiceRecorded;

/**
 * Dòng hóa đơn mua vào, ánh xạ {@code pur.supplier_invoice_line}: một dòng nhận hàng, số lượng theo đơn vị cơ sở, đơn giá hóa
 * đơn, thuế, giá tạm của phần đó. Phần chênh lệch vào tồn và vào hàng đã xuất ({@code stock_adjustment},
 * {@code issued_adjustment}) do service ghi bằng JDBC lúc duyệt đủ cấp ({@code updatable = false} ở đây), nên lần duyệt không
 * thành "sửa dòng" trong lịch sử.
 */
@Entity
@Table(schema = "pur", name = "supplier_invoice_line")
@AuditTrail
public class SupplierInvoiceLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng (đã tính thành tiền, thuế, giá tạm). */
    record Content(
            UUID receiptLineId,
            UUID stockMoveLineId,
            UUID purchaseOrderLineId,
            UUID itemId,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount,
            BigDecimal provisionalAmount) {

        Content {
            Objects.requireNonNull(receiptLineId, "receiptLineId");
            Objects.requireNonNull(stockMoveLineId, "stockMoveLineId");
            Objects.requireNonNull(purchaseOrderLineId, "purchaseOrderLineId");
            Objects.requireNonNull(itemId, "itemId");
            quantity = Amounts.quantity(quantity);
            unitPrice = Amounts.unitPrice(unitPrice);
            amount = Amounts.vnd(amount);
            Objects.requireNonNull(vatCategory, "vatCategory");
            vatRate = Amounts.quantity(vatRate);
            vatAmount = Amounts.vnd(vatAmount);
            provisionalAmount = Amounts.vnd(provisionalAmount);
        }

        /** Chênh lệch giữa tiền hóa đơn và giá tạm (dương là hóa đơn cao hơn). */
        BigDecimal delta() {
            return amount.subtract(provisionalAmount);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "supplier_invoice_id", nullable = false, updatable = false)
    private SupplierInvoice invoice;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "receipt_line_id", nullable = false)
    private UUID receiptLineId;

    @Column(name = "stock_move_line_id", nullable = false)
    private UUID stockMoveLineId;

    @Column(name = "purchase_order_line_id", nullable = false)
    private UUID purchaseOrderLineId;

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

    @Column(name = "provisional_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal provisionalAmount;

    @Column(name = "stock_adjustment", insertable = false, updatable = false, precision = 19, scale = 0)
    private @Nullable BigDecimal stockAdjustment;

    @Column(name = "issued_adjustment", insertable = false, updatable = false, precision = 19, scale = 0)
    private @Nullable BigDecimal issuedAdjustment;

    protected SupplierInvoiceLine() {
        this.receiptLineId = new UUID(0, 0);
        this.stockMoveLineId = new UUID(0, 0);
        this.purchaseOrderLineId = new UUID(0, 0);
        this.itemId = new UUID(0, 0);
        this.quantity = BigDecimal.ZERO;
        this.unitPrice = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
        this.vatCategory = VatCategory.STANDARD;
        this.vatRate = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.provisionalAmount = BigDecimal.ZERO;
    }

    SupplierInvoiceLine(SupplierInvoice invoice, int lineNo, Content content) {
        this();
        this.invoice = Objects.requireNonNull(invoice, "invoice");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return SupplierInvoiceRecorded.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return invoice.requireId();
    }

    void change(Content content) {
        this.receiptLineId = content.receiptLineId();
        this.stockMoveLineId = content.stockMoveLineId();
        this.purchaseOrderLineId = content.purchaseOrderLineId();
        this.itemId = content.itemId();
        this.quantity = content.quantity();
        this.unitPrice = content.unitPrice();
        this.amount = content.amount();
        this.vatCategory = content.vatCategory();
        this.vatRate = content.vatRate();
        this.vatAmount = content.vatAmount();
        this.provisionalAmount = content.provisionalAmount();
    }

    /** Nội dung hiện tại của dòng (để kiểm lại lúc trình và lúc duyệt). */
    Content content() {
        return new Content(
                receiptLineId,
                stockMoveLineId,
                purchaseOrderLineId,
                itemId,
                quantity,
                unitPrice,
                amount,
                vatCategory,
                vatRate,
                vatAmount,
                provisionalAmount);
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getReceiptLineId() {
        return receiptLineId;
    }

    public UUID getStockMoveLineId() {
        return stockMoveLineId;
    }

    public UUID getPurchaseOrderLineId() {
        return purchaseOrderLineId;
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

    public BigDecimal getProvisionalAmount() {
        return provisionalAmount;
    }

    public @Nullable BigDecimal getStockAdjustment() {
        return stockAdjustment;
    }

    public @Nullable BigDecimal getIssuedAdjustment() {
        return issuedAdjustment;
    }

    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("receiptLineId", receiptLineId);
        content.put("stockMoveLineId", stockMoveLineId);
        content.put("purchaseOrderLineId", purchaseOrderLineId);
        content.put("itemId", itemId);
        content.put("quantity", quantity);
        content.put("unitPrice", unitPrice);
        content.put("amount", amount);
        content.put("vatCategory", vatCategory.name());
        content.put("vatRate", vatRate);
        content.put("vatAmount", vatAmount);
        content.put("provisionalAmount", provisionalAmount);
        content.put("stockAdjustment", stockAdjustment == null ? null : Amounts.vnd(stockAdjustment));
        content.put("issuedAdjustment", issuedAdjustment == null ? null : Amounts.vnd(issuedAdjustment));
        return content;
    }
}
