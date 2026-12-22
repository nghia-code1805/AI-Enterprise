package vn.mep.inventory.internal.stock;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.TenantEntity;

/** Dòng tồn theo mặt hàng × kho × vị trí × lô, chỉ để đọc qua API; ghi chỉ qua {@link StockLedger} (JDBC). */
@Entity
@Immutable
@Table(schema = "inv", name = "stock_location_balance")
public class StockLocationBalanceRow extends TenantEntity {

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "warehouse_id", nullable = false)
    private UUID warehouseId;

    @Column(name = "location_id")
    private @Nullable UUID locationId;

    @Column(name = "lot_id")
    private @Nullable UUID lotId;

    @Column(name = "serial", nullable = false)
    private boolean serial;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    protected StockLocationBalanceRow() {
        this.itemId = new UUID(0, 0);
        this.warehouseId = new UUID(0, 0);
        this.quantity = BigDecimal.ZERO;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public @Nullable UUID getLocationId() {
        return locationId;
    }

    public @Nullable UUID getLotId() {
        return lotId;
    }

    public boolean isSerial() {
        return serial;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }
}
