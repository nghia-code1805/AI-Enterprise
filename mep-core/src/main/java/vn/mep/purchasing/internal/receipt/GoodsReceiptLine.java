package vn.mep.purchasing.internal.receipt;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Một dòng phiếu nhập kho theo đơn mua đã ghi sổ, ánh xạ {@code pur.receipt_line} (thiết kế GĐ 2 mục 5.3, tên trong thiết kế là
 * {@code invoiced_receipt_line}). Không phải chứng từ và không phải dòng chứng từ: chỉ sinh ra khi phiếu nhập ghi sổ, đổi khi hóa
 * đơn mua duyệt đủ cấp ({@link #invoice}), hàng được trả ({@link #giveBack}), công nợ được giảm ({@link #credit}) hoặc phiếu nhập
 * bị đảo ({@link #markReversed}), luôn dưới khóa {@code FOR UPDATE} của đơn mua. Không xóa.
 * <p>
 * Mỗi bước đóng một phần giá tạm ở 3388 (ADR 0068): lên hóa đơn và trả hàng đóng, giảm công nợ mở lại. Bước làm số lượng khép lại nhận
 * phần tiền còn sót nên 3388 của dòng về đúng 0.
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

    @Column(name = "returned_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal returnedQuantity = Amounts.quantity(BigDecimal.ZERO);

    @Column(name = "returned_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal returnedAmount = Amounts.vnd(BigDecimal.ZERO);

    @Column(name = "credited_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal creditedQuantity = Amounts.quantity(BigDecimal.ZERO);

    @Column(name = "credited_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal creditedAmount = Amounts.vnd(BigDecimal.ZERO);

    @Column(name = "landed_cost_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal landedCostAmount = Amounts.vnd(BigDecimal.ZERO);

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

    /** Phần còn trả lại nhà cung cấp được (đơn vị cơ sở). */
    public BigDecimal returnableQuantity() {
        return baseQuantity.subtract(returnedQuantity);
    }

    /**
     * Giá tạm của {@code quantity} đơn vị lên hóa đơn hoặc trả lại. Bước khép dòng nhận hàng (giữ lại đúng bằng số phải trả tiền) nhận phần
     * giá tạm còn lại, bước khác chia theo tỷ lệ số lượng, làm tròn VND.
     */
    public BigDecimal provisionalFor(BigDecimal quantity) {
        BigDecimal left = amount.subtract(settledAmount()).max(BigDecimal.ZERO);
        int closing = settledQuantity().add(quantity).compareTo(baseQuantity);
        if (closing == 0) {
            return left;
        }
        BigDecimal share = shareOf(quantity);
        return closing < 0 ? share.min(left) : share;
    }

    /** Giá tạm của {@code quantity} đơn vị được giảm công nợ: chiều ngược của {@link #provisionalFor}. */
    public BigDecimal provisionalOfCredit(BigDecimal quantity) {
        if (settledQuantity().subtract(quantity).compareTo(baseQuantity) == 0) {
            return settledAmount().subtract(amount).max(BigDecimal.ZERO);
        }
        return shareOf(quantity);
    }

    /**
     * Số lượng mà chênh lệch giá trải đều lên: số lớn hơn giữa phần giữ lại và phần phải trả tiền. Hàng đã trả không còn gánh chênh lệch,
     * trừ khi hóa đơn vẫn tính cả nó.
     */
    public BigDecimal adjustmentBase() {
        return returnableQuantity().max(payableQuantity());
    }

    /** Bước còn thiếu của lần nhận; trống khi số giữ lại đúng bằng số phải trả tiền. */
    public @Nullable ReceiptLineState state() {
        if (reversed) {
            return null;
        }
        if (creditedQuantity.compareTo(returnedQuantity) > 0) {
            return ReceiptLineState.AWAITING_RETURN;
        }
        int kept = returnableQuantity().compareTo(payableQuantity());
        if (kept == 0) {
            return null;
        }
        return kept > 0 ? ReceiptLineState.AWAITING_INVOICE : ReceiptLineState.AWAITING_CREDIT_NOTE;
    }

    /** Số phải trả tiền: đã lên hóa đơn trừ đã giảm. */
    private BigDecimal payableQuantity() {
        return invoicedQuantity.subtract(creditedQuantity);
    }

    private BigDecimal settledQuantity() {
        return payableQuantity().add(returnedQuantity);
    }

    private BigDecimal settledAmount() {
        return invoicedAmount.subtract(creditedAmount).add(returnedAmount);
    }

    private BigDecimal shareOf(BigDecimal quantity) {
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

    /** Xuất trả nhà cung cấp. Người gọi đã khóa đơn mua và dòng này. */
    public void giveBack(BigDecimal quantity, BigDecimal provisional) {
        if (reversed || quantity.compareTo(returnableQuantity()) > 0) {
            throw new IllegalStateException("Dòng nhận hàng " + getId() + " không trả thêm được.");
        }
        this.returnedQuantity = Amounts.quantity(returnedQuantity.add(quantity));
        this.returnedAmount = Amounts.vnd(returnedAmount.add(provisional));
    }

    /** Phiếu xuất trả bị đảo: hàng về lại kho. */
    public void takeBack(BigDecimal quantity, BigDecimal provisional) {
        if (quantity.compareTo(returnedQuantity) > 0) {
            throw new IllegalStateException("Dòng nhận hàng " + getId() + " có ít hơn phần trả bị đảo.");
        }
        this.returnedQuantity = Amounts.quantity(returnedQuantity.subtract(quantity));
        this.returnedAmount = Amounts.vnd(returnedAmount.subtract(provisional));
    }

    /** Giảm công nợ do trả hàng. Người gọi đã khóa hóa đơn, đơn mua và dòng này. */
    public void credit(BigDecimal quantity, BigDecimal provisional) {
        if (reversed || quantity.compareTo(payableQuantity()) > 0) {
            throw new IllegalStateException("Dòng nhận hàng " + getId() + " không giảm công nợ thêm được.");
        }
        this.creditedQuantity = Amounts.quantity(creditedQuantity.add(quantity));
        this.creditedAmount = Amounts.vnd(creditedAmount.add(provisional));
    }

    /** Chứng từ giảm công nợ bị đảo. */
    public void uncredit(BigDecimal quantity, BigDecimal provisional) {
        if (quantity.compareTo(creditedQuantity) > 0) {
            throw new IllegalStateException("Dòng nhận hàng " + getId() + " có ít hơn phần giảm bị đảo.");
        }
        this.creditedQuantity = Amounts.quantity(creditedQuantity.subtract(quantity));
        this.creditedAmount = Amounts.vnd(creditedAmount.subtract(provisional));
    }

    /** Giá tạm của phần hàng còn giữ: trọng số chia chi phí mua hàng. */
    public BigDecimal keptProvisional() {
        return amount.subtract(returnedAmount).max(BigDecimal.ZERO);
    }

    /** Chia chi phí mua hàng vào lần nhận; số âm khi hóa đơn chi phí bị đảo. Người gọi đã khóa đơn mua và dòng này. */
    public void addLandedCost(BigDecimal delta) {
        BigDecimal changed = Amounts.vnd(landedCostAmount.add(delta));
        if (reversed || changed.signum() < 0) {
            throw new IllegalStateException(
                    "Dòng nhận hàng " + getId() + " không nhận được chi phí mua hàng " + delta + ".");
        }
        this.landedCostAmount = changed;
    }

    /** Phiếu nhập bị đảo. Người gọi đã kiểm dòng chưa có trên hóa đơn, chưa có hàng trả và chưa gánh chi phí mua hàng. */
    public void markReversed() {
        if (invoicedQuantity.signum() != 0 || returnedQuantity.signum() != 0 || landedCostAmount.signum() != 0) {
            throw new IllegalStateException(
                    "Dòng nhận hàng " + getId() + " đã có hóa đơn, hàng trả hoặc chi phí mua hàng, không đảo được.");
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

    public BigDecimal getReturnedQuantity() {
        return returnedQuantity;
    }

    public BigDecimal getReturnedAmount() {
        return returnedAmount;
    }

    public BigDecimal getCreditedQuantity() {
        return creditedQuantity;
    }

    public BigDecimal getCreditedAmount() {
        return creditedAmount;
    }

    public BigDecimal getLandedCostAmount() {
        return landedCostAmount;
    }

    public boolean isReversed() {
        return reversed;
    }
}
