package vn.mep.masterdata.internal.item;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Mã vạch của một mặt hàng ở một đơn vị tính, ánh xạ {@code md.item_barcode} (GĐ 5 lát 5b). Mã, mặt hàng và đơn vị không đổi sau khi tạo;
 * gắn nhầm thì ngừng dùng rồi thêm dòng mới.
 */
@Entity
@Table(schema = "md", name = "item_barcode")
@AuditTrail
public class ItemBarcode extends TenantEntity {

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "uom_id", nullable = false, updatable = false)
    private UUID uomId;

    @Column(name = "code", nullable = false, updatable = false, length = 100)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MasterStatus status;

    /** Dành cho JPA. */
    protected ItemBarcode() {
        this(new UUID(0L, 0L), new UUID(0L, 0L), "");
    }

    ItemBarcode(UUID itemId, UUID uomId, String code) {
        this.itemId = Objects.requireNonNull(itemId, "itemId");
        this.uomId = Objects.requireNonNull(uomId, "uomId");
        this.code = Objects.requireNonNull(code, "code");
        this.status = MasterStatus.ACTIVE;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getUomId() {
        return uomId;
    }

    public String getCode() {
        return code;
    }

    public MasterStatus getStatus() {
        return status;
    }

    void changeStatus(MasterStatus newStatus) {
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
