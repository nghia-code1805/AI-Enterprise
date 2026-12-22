package vn.mep.inventory.internal.stock;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.TenantEntity;

/** Dòng tồn theo mặt hàng × kho, chỉ để đọc qua API; ghi chỉ qua {@link StockLedger} (JDBC). */
@Entity
@Immutable
@Table(schema = "inv", name = "stock_balance")
public class StockBalanceRow extends TenantEntity {

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "warehouse_id", nullable = false)
    private UUID warehouseId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "value", nullable = false, precision = 19, scale = 0)
    private BigDecimal value;

    @Column(name = "reserved_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal reservedQuantity;

    @Column(name = "last_move_at")
    private @Nullable Instant lastMoveAt;

    protected StockBalanceRow() {
        this.itemId = new UUID(0, 0);
        this.warehouseId = new UUID(0, 0);
        this.quantity = BigDecimal.ZERO;
        this.value = BigDecimal.ZERO;
        this.reservedQuantity = BigDecimal.ZERO;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getValue() {
        return value;
    }

    public BigDecimal getReservedQuantity() {
        return reservedQuantity;
    }

    public @Nullable Instant getLastMoveAt() {
        return lastMoveAt;
    }
}
