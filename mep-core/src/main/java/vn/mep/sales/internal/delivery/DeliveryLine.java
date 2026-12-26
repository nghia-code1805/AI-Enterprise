package vn.mep.sales.internal.delivery;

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
 * Một dòng phiếu xuất kho theo đơn bán đã ghi sổ, ánh xạ {@code sal.delivery_line}. Không phải chứng từ và không phải dòng chứng
 * từ: chỉ sinh ra khi phiếu xuất ghi sổ, đổi khi hóa đơn bán lập từ nó được duyệt đủ cấp ({@link #invoice}) hoặc phiếu xuất bị đảo ({@link #markReversed}),
 * luôn dưới khóa {@code FOR UPDATE} của đơn bán. Không xóa.
 */
@Entity
@Table(schema = "sal", name = "delivery_line")
public class DeliveryLine extends TenantEntity {

    @Column(name = "sales_order_id", nullable = false, updatable = false)
    private UUID salesOrderId;

    @Column(name = "sales_order_line_id", nullable = false, updatable = false)
    private UUID salesOrderLineId;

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

    @Column(name = "delivered_on", nullable = false, updatable = false)
    private LocalDate deliveredOn;

    @Column(name = "base_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal baseQuantity;

    @Column(name = "cost_amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal costAmount;

    @Column(name = "consignment", nullable = false, updatable = false)
    private boolean consignment;

    @Column(name = "invoiced_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal invoicedQuantity;

    @Column(name = "reversed", nullable = false)
    private boolean reversed;

    /** Nội dung lúc phiếu xuất ghi sổ. */
    public record Content(
            UUID salesOrderId,
            UUID salesOrderLineId,
            UUID stockMoveId,
            UUID stockMoveLineId,
            UUID itemId,
            UUID warehouseId,
            UUID orgUnitId,
            LocalDate deliveredOn,
            BigDecimal baseQuantity,
            BigDecimal costAmount,
            boolean consignment) {

        public Content {
            Objects.requireNonNull(salesOrderId, "salesOrderId");
            Objects.requireNonNull(salesOrderLineId, "salesOrderLineId");
            Objects.requireNonNull(stockMoveId, "stockMoveId");
            Objects.requireNonNull(stockMoveLineId, "stockMoveLineId");
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(deliveredOn, "deliveredOn");
            baseQuantity = Amounts.quantity(baseQuantity);
            costAmount = Amounts.vnd(costAmount);
        }
    }

    protected DeliveryLine() {
        this.salesOrderId = new UUID(0, 0);
        this.salesOrderLineId = new UUID(0, 0);
        this.stockMoveId = new UUID(0, 0);
        this.stockMoveLineId = new UUID(0, 0);
        this.itemId = new UUID(0, 0);
        this.warehouseId = new UUID(0, 0);
        this.orgUnitId = new UUID(0, 0);
        this.deliveredOn = LocalDate.EPOCH;
        this.baseQuantity = BigDecimal.ZERO;
        this.costAmount = BigDecimal.ZERO;
        this.invoicedQuantity = BigDecimal.ZERO;
    }

    public DeliveryLine(Content content) {
        this.salesOrderId = content.salesOrderId();
        this.salesOrderLineId = content.salesOrderLineId();
        this.stockMoveId = content.stockMoveId();
        this.stockMoveLineId = content.stockMoveLineId();
        this.itemId = content.itemId();
        this.warehouseId = content.warehouseId();
        this.orgUnitId = content.orgUnitId();
        this.deliveredOn = content.deliveredOn();
        this.baseQuantity = content.baseQuantity();
        this.costAmount = content.costAmount();
        this.consignment = content.consignment();
        this.invoicedQuantity = Amounts.quantity(BigDecimal.ZERO);
    }

    /** Phiếu xuất bị đảo. Người gọi đã kiểm dòng chưa có trên hóa đơn. */
    public void markReversed() {
        if (invoicedQuantity.signum() != 0) {
            throw new IllegalStateException("Dòng giao hàng " + getId() + " đã có hóa đơn, không đảo được.");
        }
        this.reversed = true;
    }

    /** Số còn chưa lập hóa đơn (đơn vị cơ sở). */
    public BigDecimal remainingQuantity() {
        return baseQuantity.subtract(invoicedQuantity);
    }

    /** Hóa đơn bán duyệt đủ cấp. Người gọi giữ khóa của dòng và đã kiểm số còn lại. */
    public void invoice(BigDecimal quantity) {
        if (reversed || quantity.signum() <= 0 || quantity.compareTo(remainingQuantity()) > 0) {
            throw new IllegalStateException("Dòng giao hàng " + getId() + " không lập được hóa đơn cho " + quantity);
        }
        this.invoicedQuantity = Amounts.quantity(invoicedQuantity.add(quantity));
    }

    /** Hủy hóa đơn bán bị từ chối phát hành: trả lại phần của nó (ADR 0069). Người gọi giữ khóa của dòng. */
    public void uninvoice(BigDecimal quantity) {
        if (quantity.signum() <= 0 || quantity.compareTo(invoicedQuantity) > 0) {
            throw new IllegalStateException("Dòng giao hàng " + getId() + " không có " + quantity + " trên hóa đơn");
        }
        this.invoicedQuantity = Amounts.quantity(invoicedQuantity.subtract(quantity));
    }

    public UUID getSalesOrderId() {
        return salesOrderId;
    }

    public UUID getSalesOrderLineId() {
        return salesOrderLineId;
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

    public LocalDate getDeliveredOn() {
        return deliveredOn;
    }

    public BigDecimal getBaseQuantity() {
        return baseQuantity;
    }

    public BigDecimal getCostAmount() {
        return costAmount;
    }

    public boolean isConsignment() {
        return consignment;
    }

    public BigDecimal getInvoicedQuantity() {
        return invoicedQuantity;
    }

    public boolean isReversed() {
        return reversed;
    }
}
