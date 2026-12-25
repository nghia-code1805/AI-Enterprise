package vn.mep.inventory.internal.placement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/** Một dòng chuyển ô đã ghi, chỉ đọc; ghi bằng JDBC ở {@link BinTransferService}. */
@Entity
@Immutable
@Table(schema = "inv", name = "bin_transfer")
public class BinTransfer {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id = new UUID(0, 0);

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId = new UUID(0, 0);

    @Column(name = "batch_id", nullable = false)
    private UUID batchId = new UUID(0, 0);

    @Column(name = "warehouse_id", nullable = false)
    private UUID warehouseId = new UUID(0, 0);

    @Column(name = "item_id", nullable = false)
    private UUID itemId = new UUID(0, 0);

    @Column(name = "lot_id")
    private @Nullable UUID lotId;

    @Column(name = "from_location_id")
    private @Nullable UUID fromLocationId;

    @Column(name = "to_location_id")
    private @Nullable UUID toLocationId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity = BigDecimal.ZERO;

    @Column(name = "note", length = 500)
    private @Nullable String note;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.EPOCH;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy = new UUID(0, 0);

    protected BinTransfer() {}

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getBatchId() {
        return batchId;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public UUID getItemId() {
        return itemId;
    }

    public @Nullable UUID getLotId() {
        return lotId;
    }

    public @Nullable UUID getFromLocationId() {
        return fromLocationId;
    }

    public @Nullable UUID getToLocationId() {
        return toLocationId;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public @Nullable String getNote() {
        return note;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }
}
