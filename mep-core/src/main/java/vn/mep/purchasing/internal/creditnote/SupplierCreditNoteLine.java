package vn.mep.purchasing.internal.creditnote;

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
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;
import vn.mep.purchasing.events.SupplierCreditNoteRecorded;

/**
 * Dòng chứng từ giảm công nợ, ánh xạ {@code pur.supplier_credit_note_line}: một dòng hóa đơn gốc, số lượng (đơn vị cơ sở, trống khi giảm
 * giá), tiền trước thuế và thuế theo thuế suất gốc. Phần chia vào tồn và 632 của giảm giá ghi bằng JDBC lúc duyệt đủ cấp.
 */
@Entity
@Table(schema = "pur", name = "supplier_credit_note_line")
@AuditTrail
public class SupplierCreditNoteLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng (đã tính tiền, thuế, giá tạm). */
    record Content(
            UUID supplierInvoiceLineId,
            UUID receiptLineId,
            UUID stockMoveLineId,
            UUID itemId,
            @Nullable BigDecimal quantity,
            BigDecimal amount,
            BigDecimal vatRate,
            BigDecimal vatAmount,
            BigDecimal provisionalAmount) {

        Content {
            Objects.requireNonNull(supplierInvoiceLineId, "supplierInvoiceLineId");
            Objects.requireNonNull(receiptLineId, "receiptLineId");
            Objects.requireNonNull(stockMoveLineId, "stockMoveLineId");
            Objects.requireNonNull(itemId, "itemId");
            quantity = quantity == null ? null : Amounts.quantity(quantity);
            amount = Amounts.vnd(amount);
            vatRate = Amounts.quantity(vatRate);
            vatAmount = Amounts.vnd(vatAmount);
            provisionalAmount = Amounts.vnd(provisionalAmount);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "supplier_credit_note_id", nullable = false, updatable = false)
    private SupplierCreditNote note;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "supplier_invoice_line_id", nullable = false)
    private UUID supplierInvoiceLineId;

    @Column(name = "receipt_line_id", nullable = false)
    private UUID receiptLineId;

    @Column(name = "stock_move_line_id", nullable = false)
    private UUID stockMoveLineId;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "quantity", precision = 19, scale = 4)
    private @Nullable BigDecimal quantity;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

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

    protected SupplierCreditNoteLine() {
        this.supplierInvoiceLineId = new UUID(0, 0);
        this.receiptLineId = new UUID(0, 0);
        this.stockMoveLineId = new UUID(0, 0);
        this.itemId = new UUID(0, 0);
        this.amount = BigDecimal.ZERO;
        this.vatRate = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.provisionalAmount = BigDecimal.ZERO;
    }

    SupplierCreditNoteLine(SupplierCreditNote note, int lineNo, Content content) {
        this();
        this.note = Objects.requireNonNull(note, "note");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return SupplierCreditNoteRecorded.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return note.requireId();
    }

    void change(Content content) {
        this.supplierInvoiceLineId = content.supplierInvoiceLineId();
        this.receiptLineId = content.receiptLineId();
        this.stockMoveLineId = content.stockMoveLineId();
        this.itemId = content.itemId();
        this.quantity = content.quantity();
        this.amount = content.amount();
        this.vatRate = content.vatRate();
        this.vatAmount = content.vatAmount();
        this.provisionalAmount = content.provisionalAmount();
    }

    Content content() {
        return new Content(
                supplierInvoiceLineId,
                receiptLineId,
                stockMoveLineId,
                itemId,
                quantity,
                amount,
                vatRate,
                vatAmount,
                provisionalAmount);
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getSupplierInvoiceLineId() {
        return supplierInvoiceLineId;
    }

    public UUID getReceiptLineId() {
        return receiptLineId;
    }

    public UUID getStockMoveLineId() {
        return stockMoveLineId;
    }

    public UUID getItemId() {
        return itemId;
    }

    public @Nullable BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getAmount() {
        return amount;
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
        content.put("supplierInvoiceLineId", supplierInvoiceLineId);
        content.put("receiptLineId", receiptLineId);
        content.put("stockMoveLineId", stockMoveLineId);
        content.put("itemId", itemId);
        content.put("quantity", quantity == null ? null : Amounts.quantity(quantity));
        content.put("amount", Amounts.vnd(amount));
        content.put("vatRate", Amounts.quantity(vatRate));
        content.put("vatAmount", Amounts.vnd(vatAmount));
        content.put("provisionalAmount", Amounts.vnd(provisionalAmount));
        content.put("stockAdjustment", stockAdjustment == null ? null : Amounts.vnd(stockAdjustment));
        content.put("issuedAdjustment", issuedAdjustment == null ? null : Amounts.vnd(issuedAdjustment));
        return content;
    }
}
