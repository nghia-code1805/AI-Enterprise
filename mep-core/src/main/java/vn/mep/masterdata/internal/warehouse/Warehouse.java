package vn.mep.masterdata.internal.warehouse;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Kho, ánh xạ {@code md.warehouse}. Mã và loại kho không đổi sau khi tạo; kho thuộc một đơn vị tổ chức. */
@Entity
@Table(schema = "md", name = "warehouse")
@AuditTrail
public class Warehouse extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "warehouse_type", nullable = false, updatable = false)
    private WarehouseType warehouseType;

    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;

    @Column(name = "address", length = 500)
    private @Nullable String address;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MasterStatus status;

    /** Chữ để tìm (mã, tên đã bỏ dấu), do database sinh; chỉ dùng trong điều kiện truy vấn (ADR 0072). */
    @Column(name = "search_text", insertable = false, updatable = false)
    private @Nullable String searchText;

    /** Dành cho JPA. */
    protected Warehouse() {
        this.code = "";
        this.name = "";
        this.warehouseType = WarehouseType.STANDARD;
        this.orgUnitId = new UUID(0L, 0L);
        this.status = MasterStatus.ACTIVE;
    }

    public Warehouse(String code, String name, WarehouseType warehouseType, UUID orgUnitId, @Nullable String address) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.warehouseType = Objects.requireNonNull(warehouseType, "warehouseType");
        this.orgUnitId = Objects.requireNonNull(orgUnitId, "orgUnitId");
        this.address = address;
        this.status = MasterStatus.ACTIVE;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public WarehouseType getWarehouseType() {
        return warehouseType;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public @Nullable String getAddress() {
        return address;
    }

    public MasterStatus getStatus() {
        return status;
    }

    public void update(String newName, UUID newOrgUnitId, @Nullable String newAddress, MasterStatus newStatus) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.orgUnitId = Objects.requireNonNull(newOrgUnitId, "newOrgUnitId");
        this.address = newAddress;
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
