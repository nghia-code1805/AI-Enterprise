package vn.mep.purchasing.internal.receipt;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Một dòng phiếu nhập kho theo đơn mua đã ghi sổ, ánh xạ {@code pur.receipt_line} (thiết kế GĐ 2 mục 5.3, tên trong thiết kế là
 * {@code invoiced_receipt_line}). Không phải chứng từ và không phải dòng chứng từ: chỉ sinh ra khi phiếu nhập ghi sổ, đổi khi hóa
 * đơn mua duyệt đủ cấp ({@link #invoice}) hoặc phiếu nhập bị đảo ({@link #markReversed}), luôn dưới khóa {@code FOR UPDATE} của
 * đơn mua. Không xóa.
 */
@Entity
@Table(schema = "pur", name = "receipt_line")
public class GoodsReceiptLine extends TenantEntity {

    @Column(name = "purchase_order_id", nullable = false, updatable = false)
    private UUID purchaseOrderId;

    @Column(name = "purchase_order_line_id", nullable = false, updatable = false)
    private UUID purchaseOrderLineId;

    @Column(name = "stock_move_id", nullable = false, updatable = false)
    private UUID stockMoveId;

    @Column(name = "stock_move_line_id", nullable = false, updatable = false)
    private UUID stockMoveLineId;

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private UUID warehouseId;

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private UUID orgUnitId;

    @Column(name = "received_on", nullable = false, updatable = false)
    private LocalDate receivedOn;

    @Column(name = "base_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal baseQuantity;

    @Column(name = "rejected_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal rejectedQuantity;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "invoiced_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal invoicedQuantity;

    @Column(name = "invoiced_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal invoicedAmount;

    @Column(name = "reversed", nullable = false)
    private boolean reversed;

    /** Nội dung lúc phiếu nhập ghi sổ. */
    public record Content(
            UUID purchaseOrderId,
            UUID purchaseOrderLineId,
            UUID stockMoveId,
            UUID stockMoveLineId,
            UUID itemId,
            UUID warehouseId,
            UUID orgUnitId,
            LocalDate receivedOn,
            BigDecimal baseQuantity,
            BigDecimal rejectedQuantity,
            BigDecimal amount) {

        public Content {
            Objects.requireNonNull(purchaseOrderId, "purchaseOrderId");
            Objects.requireNonNull(purchaseOrderLineId, "purchaseOrderLineId");
            Objects.requireNonNull(stockMoveId, "stockMoveId");
            Objects.requireNonNull(stockMoveLineId, "stockMoveLineId");
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(receivedOn, "receivedOn");
            baseQuantity = Amounts.quantity(baseQuantity);
            rejectedQuantity = Amounts.quantity(rejectedQuantity);
            amount = Amounts.vnd(amount);
        }
    }

    protected GoodsReceiptLine() {
        this.purchaseOrderId = new UUID(0, 0);
        this.purchaseOrderLineId = new UUID(0, 0);
        this.stockMoveId = new UUID(0, 0);
        this.stockMoveLineId = new UUID(0, 0);
        this.itemId = new UUID(0, 0);
        this.warehouseId = new UUID(0, 0);
        this.orgUnitId = new UUID(0, 0);
        this.receivedOn = LocalDate.EPOCH;
        this.baseQuantity = BigDecimal.ZERO;
        this.rejectedQuantity = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
        this.invoicedQuantity = BigDecimal.ZERO;
        this.invoicedAmount = BigDecimal.ZERO;
    }

    public GoodsReceiptLine(Content content) {
        this.purchaseOrderId = content.purchaseOrderId();
        this.purchaseOrderLineId = content.purchaseOrderLineId();
        this.stockMoveId = content.stockMoveId();
        this.stockMoveLineId = content.stockMoveLineId();
        this.itemId = content.itemId();
        this.warehouseId = content.warehouseId();
        this.orgUnitId = content.orgUnitId();
        this.receivedOn = content.receivedOn();
        this.baseQuantity = content.baseQuantity();
        this.rejectedQuantity = content.rejectedQuantity();
        this.amount = content.amount();
        this.invoicedQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.invoicedAmount = Amounts.vnd(BigDecimal.ZERO);
    }

    /** Phần chưa lập hóa đơn (đơn vị cơ sở). */
    public BigDecimal remainingQuantity() {
        return baseQuantity.subtract(invoicedQuantity);
    }

    /**
     * Giá tạm của {@code quantity} đơn vị: phần cuối cùng của dòng nhận phần giá tạm còn lại (để tổng giá tạm đóng đúng bằng
     * giá trị nhập và 3388 về 0), phần giữa chừng chia theo tỷ lệ số lượng, làm tròn VND.
     */
    public BigDecimal provisionalFor(BigDecimal quantity) {
        if (quantity.compareTo(remainingQuantity()) >= 0) {
            return amount.subtract(invoicedAmount);
        }
        return Amounts.divide(amount.multiply(quantity), baseQuantity, Amounts.VND_SCALE);
    }

    /** Ghi phần vừa lập hóa đơn. Người gọi đã khóa đơn mua và dòng này, đã kiểm không vượt phần còn lại. */
    public void invoice(BigDecimal quantity, BigDecimal provisional) {
        if (reversed || quantity.compareTo(remainingQuantity()) > 0) {
            throw new IllegalStateException("Dòng nhận hàng " + getId() + " không lập hóa đơn thêm được.");
        }
        this.invoicedQuantity = Amounts.quantity(invoicedQuantity.add(quantity));
        this.invoicedAmount = Amounts.vnd(invoicedAmount.add(provisional));
    }

    /** Trả lại phần của một hóa đơn bị đảo. Người gọi đã khóa đơn mua và dòng này. */
    public void uninvoice(BigDecimal quantity, BigDecimal provisional) {
        if (quantity.compareTo(invoicedQuantity) > 0 || provisional.compareTo(invoicedAmount) > 0) {
            throw new IllegalStateException("Dòng nhận hàng " + getId() + " có ít hơn phần hóa đơn bị đảo.");
        }
        this.invoicedQuantity = Amounts.quantity(invoicedQuantity.subtract(quantity));
        this.invoicedAmount = Amounts.vnd(invoicedAmount.subtract(provisional));
    }

    /** Phiếu nhập bị đảo. Người gọi đã kiểm dòng chưa có trên hóa đơn. */
    public void markReversed() {
        if (invoicedQuantity.signum() != 0) {
            throw new IllegalStateException("Dòng nhận hàng " + getId() + " đã có hóa đơn, không đảo được.");
        }
        this.reversed = true;
    }

    public UUID getPurchaseOrderId() {
        return purchaseOrderId;
    }

    public UUID getPurchaseOrderLineId() {
        return purchaseOrderLineId;
    }

    public UUID getStockMoveId() {
        return stockMoveId;
    }

    public UUID getStockMoveLineId() {
        return stockMoveLineId;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public LocalDate getReceivedOn() {
        return receivedOn;
    }

    public BigDecimal getBaseQuantity() {
        return baseQuantity;
    }

    public BigDecimal getRejectedQuantity() {
        return rejectedQuantity;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getInvoicedQuantity() {
        return invoicedQuantity;
    }

    public BigDecimal getInvoicedAmount() {
        return invoicedAmount;
    }

    public boolean isReversed() {
        return reversed;
    }
}
