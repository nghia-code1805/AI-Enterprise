package vn.mep.inventory.internal.placement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Cấu hình của một mặt hàng ở một kho, ánh xạ {@code inv.item_warehouse_setting}; mỗi cặp một dòng, không xóa. */
@Entity
@Table(schema = "inv", name = "item_warehouse_setting")
@AuditTrail
public class ItemWarehouseSetting extends TenantEntity {

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId = new UUID(0, 0);

    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private UUID warehouseId = new UUID(0, 0);

    @Column(name = "fixed_location_id")
    private @Nullable UUID fixedLocationId;

    @Column(name = "min_quantity", precision = 19, scale = 4)
    private @Nullable BigDecimal minQuantity;

    @Column(name = "expiry_warning_days")
    private @Nullable Integer expiryWarningDays;

    protected ItemWarehouseSetting() {}

    ItemWarehouseSetting(UUID itemId, UUID warehouseId) {
        this.itemId = itemId;
        this.warehouseId = warehouseId;
    }

    void change(@Nullable UUID fixedLocation, @Nullable BigDecimal minimum, @Nullable Integer warningDays) {
        this.fixedLocationId = fixedLocation;
        this.minQuantity = minimum;
        this.expiryWarningDays = warningDays;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    /** Ô dành cho mặt hàng này; trống là không có. */
    public @Nullable UUID getFixedLocationId() {
        return fixedLocationId;
    }

    /** Tồn khả dụng dưới mức này thì cảnh báo, theo đơn vị cơ sở; trống là không cảnh báo. */
    public @Nullable BigDecimal getMinQuantity() {
        return minQuantity;
    }

    /** Số ngày báo trước khi lô hết hạn; trống là theo mức mặc định. */
    public @Nullable Integer getExpiryWarningDays() {
        return expiryWarningDays;
    }

    /** Số lần khai ({@code ETag}): 1 là lần khai đầu, 0 dành cho cặp chưa khai. */
    long revision() {
        Long version = getVersion();
        return version == null ? 1 : version + 1;
    }
}
