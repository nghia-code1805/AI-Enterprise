package vn.mep.purchasing.internal.supplierinvoice;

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
import vn.mep.purchasing.events.SupplierInvoiceRecorded;

/** Phần chi phí mua hàng của một dòng dịch vụ chia cho một lần nhận hàng (ADR 0068), ánh xạ {@code pur.landed_cost_allocation}. */
@Entity
@Table(schema = "pur", name = "landed_cost_allocation")
@AuditTrail
public class LandedCostAllocation extends TenantEntity implements DocumentLine {

    /** Một phần đã kiểm: lần nhận và số tiền trước thuế. */
    record Content(UUID receiptLineId, UUID stockMoveLineId, UUID itemId, BigDecimal amount) {

        Content {
            Objects.requireNonNull(receiptLineId, "receiptLineId");
            Objects.requireNonNull(stockMoveLineId, "stockMoveLineId");
            Objects.requireNonNull(itemId, "itemId");
            amount = Amounts.vnd(amount);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "supplier_invoice_id", nullable = false, updatable = false)
    private SupplierInvoice invoice;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "service_line_id", nullable = false, updatable = false)
    private SupplierInvoiceServiceLine serviceLine;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "receipt_line_id", nullable = false)
    private UUID receiptLineId;

    @Column(name = "stock_move_line_id", nullable = false)
    private UUID stockMoveLineId;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Đặt bằng JDBC lúc duyệt đủ cấp ({@code PriceAdjustments}). */
    @Column(name = "stock_adjustment", insertable = false, updatable = false, precision = 19, scale = 0)
    private @Nullable BigDecimal stockAdjustment;

    @Column(name = "issued_adjustment", insertable = false, updatable = false, precision = 19, scale = 0)
    private @Nullable BigDecimal issuedAdjustment;

    /** Dành cho JPA. */
    protected LandedCostAllocation() {
        this.receiptLineId = new UUID(0, 0);
        this.stockMoveLineId = new UUID(0, 0);
        this.itemId = new UUID(0, 0);
        this.amount = BigDecimal.ZERO;
    }

    LandedCostAllocation(SupplierInvoice invoice, SupplierInvoiceServiceLine serviceLine, int lineNo, Content content) {
        this();
        this.invoice = Objects.requireNonNull(invoice, "invoice");
        this.serviceLine = Objects.requireNonNull(serviceLine, "serviceLine");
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

    Content content() {
        return new Content(receiptLineId, stockMoveLineId, itemId, amount);
    }

    void change(Content content) {
        this.receiptLineId = content.receiptLineId();
        this.stockMoveLineId = content.stockMoveLineId();
        this.itemId = content.itemId();
        this.amount = content.amount();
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

    public UUID getItemId() {
        return itemId;
    }

    public BigDecimal getAmount() {
        return amount;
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
        content.put("itemId", itemId);
        content.put("amount", amount);
        return content;
    }
}
