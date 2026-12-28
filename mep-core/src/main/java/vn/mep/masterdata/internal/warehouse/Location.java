package vn.mep.masterdata.internal.warehouse;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Vị trí trong kho (khu, kệ, ô), ánh xạ {@code md.location}. Mã, kho và loại không đổi sau khi tạo. */
@Entity
@Table(schema = "md", name = "location")
@AuditTrail
public class Location extends TenantEntity {

    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private UUID warehouseId;

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "location_type", nullable = false, updatable = false)
    private LocationType locationType;

    @Column(name = "parent_id")
    private @Nullable UUID parentId;

    @Column(name = "pick_order")
    private @Nullable Integer pickOrder;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MasterStatus status;

    /** Chữ để tìm (mã, tên đã bỏ dấu), do database sinh; chỉ dùng trong điều kiện truy vấn (ADR 0072). */
    @Column(name = "search_text", insertable = false, updatable = false)
    private @Nullable String searchText;

    /** Dành cho JPA. */
    protected Location() {
        this.warehouseId = new UUID(0L, 0L);
        this.code = "";
        this.name = "";
        this.locationType = LocationType.ZONE;
        this.status = MasterStatus.ACTIVE;
    }

    public Location(
            UUID warehouseId,
            String code,
            String name,
            LocationType locationType,
            @Nullable UUID parentId,
            @Nullable Integer pickOrder) {
        this.warehouseId = Objects.requireNonNull(warehouseId, "warehouseId");
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.locationType = Objects.requireNonNull(locationType, "locationType");
        this.parentId = parentId;
        this.pickOrder = pickOrder;
        this.status = MasterStatus.ACTIVE;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public LocationType getLocationType() {
        return locationType;
    }

    public @Nullable UUID getParentId() {
        return parentId;
    }

    /** Thứ tự đi lấy hàng, số nhỏ trước; trống thì đứng sau, xếp theo mã. */
    public @Nullable Integer getPickOrder() {
        return pickOrder;
    }

    public MasterStatus getStatus() {
        return status;
    }

    public void update(
            String newName, @Nullable UUID newParentId, MasterStatus newStatus, @Nullable Integer newPickOrder) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.parentId = newParentId;
        this.pickOrder = newPickOrder;
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
