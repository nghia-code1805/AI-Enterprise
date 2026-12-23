package vn.mep.sales.internal.returns;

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
import vn.mep.sales.events.SalesReturned;

/** Dòng hàng trả lại hoặc giảm giá, ánh xạ {@code sal.sales_return_line}: một dòng hóa đơn gốc, số lượng trả (đơn vị cơ sở), số tiền giảm. */
@Entity
@Table(schema = "sal", name = "sales_return_line")
@AuditTrail
public class SalesReturnLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng; {@code quantity} trống khi chỉ giảm giá. */
    record Content(
            UUID invoiceLineId,
            UUID itemId,
            @Nullable BigDecimal quantity,
            BigDecimal amount,
            BigDecimal vatRate,
            BigDecimal vatAmount) {

        Content {
            Objects.requireNonNull(invoiceLineId, "invoiceLineId");
            Objects.requireNonNull(itemId, "itemId");
            quantity = quantity == null ? null : Amounts.quantity(quantity);
            amount = Amounts.vnd(amount);
            vatRate = Amounts.quantity(vatRate);
            vatAmount = Amounts.vnd(vatAmount);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sales_return_id", nullable = false, updatable = false)
    private SalesReturn salesReturn;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "invoice_line_id", nullable = false)
    private UUID invoiceLineId;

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

    protected SalesReturnLine() {
        this.invoiceLineId = new UUID(0, 0);
        this.itemId = new UUID(0, 0);
        this.amount = BigDecimal.ZERO;
        this.vatRate = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
    }

    SalesReturnLine(SalesReturn salesReturn, int lineNo, Content content) {
        this();
        this.salesReturn = Objects.requireNonNull(salesReturn, "salesReturn");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return SalesReturned.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return salesReturn.requireId();
    }

    void change(Content content) {
        this.invoiceLineId = content.invoiceLineId();
        this.itemId = content.itemId();
        this.quantity = content.quantity();
        this.amount = content.amount();
        this.vatRate = content.vatRate();
        this.vatAmount = content.vatAmount();
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getInvoiceLineId() {
        return invoiceLineId;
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

    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("invoiceLineId", invoiceLineId);
        content.put("itemId", itemId);
        content.put("quantity", quantity);
        content.put("amount", amount);
        content.put("vatRate", vatRate);
        content.put("vatAmount", vatAmount);
        return content;
    }
}
