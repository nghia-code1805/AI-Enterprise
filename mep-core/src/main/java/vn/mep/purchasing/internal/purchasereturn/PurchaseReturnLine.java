package vn.mep.purchasing.internal.purchasereturn;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.TenantEntity;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;

/**
 * Dòng phiếu xuất trả đã ghi sổ, ánh xạ {@code pur.purchase_return_line}: lần nhận, số trả, giá tạm và giá xuất kho. Không phải dòng chứng
 * từ của {@code purchasing}; chỉ đổi khi phiếu xuất trả bị đảo.
 */
@Entity
@Table(schema = "pur", name = "purchase_return_line")
public class PurchaseReturnLine extends TenantEntity {

    @Column(name = "receipt_line_id", nullable = false, updatable = false)
    private UUID receiptLineId;

    @Column(name = "stock_move_id", nullable = false, updatable = false)
    private UUID stockMoveId;

    @Column(name = "stock_move_line_id", nullable = false, updatable = false)
    private UUID stockMoveLineId;

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private UUID orgUnitId;

    @Column(name = "returned_on", nullable = false, updatable = false)
    private LocalDate returnedOn;

    @Column(name = "base_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal baseQuantity;

    @Column(name = "provisional_amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal provisionalAmount;

    @Column(name = "cost_amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal costAmount;

    @Column(name = "reversed", nullable = false)
    private boolean reversed;

    protected PurchaseReturnLine() {
        this.receiptLineId = new UUID(0, 0);
        this.stockMoveId = new UUID(0, 0);
        this.stockMoveLineId = new UUID(0, 0);
        this.itemId = new UUID(0, 0);
        this.orgUnitId = new UUID(0, 0);
        this.returnedOn = LocalDate.EPOCH;
        this.baseQuantity = BigDecimal.ZERO;
        this.provisionalAmount = BigDecimal.ZERO;
        this.costAmount = BigDecimal.ZERO;
    }

    PurchaseReturnLine(
            GoodsReceiptLine receipt,
            UUID stockMoveId,
            UUID stockMoveLineId,
            LocalDate returnedOn,
            BigDecimal baseQuantity,
            BigDecimal provisionalAmount,
            BigDecimal costAmount) {
        this.receiptLineId = receipt.requireId();
        this.stockMoveId = stockMoveId;
        this.stockMoveLineId = stockMoveLineId;
        this.itemId = receipt.getItemId();
        this.orgUnitId = receipt.getOrgUnitId();
        this.returnedOn = returnedOn;
        this.baseQuantity = Amounts.quantity(baseQuantity);
        this.provisionalAmount = Amounts.vnd(provisionalAmount);
        this.costAmount = Amounts.vnd(costAmount);
    }

    UUID getReceiptLineId() {
        return receiptLineId;
    }

    BigDecimal getBaseQuantity() {
        return baseQuantity;
    }

    BigDecimal getProvisionalAmount() {
        return provisionalAmount;
    }

    void markReversed() {
        if (reversed) {
            throw new IllegalStateException("Dòng trả hàng " + getId() + " đã đảo.");
        }
        this.reversed = true;
    }
}
