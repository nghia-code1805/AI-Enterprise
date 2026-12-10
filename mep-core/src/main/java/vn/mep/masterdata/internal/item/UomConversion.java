package vn.mep.masterdata.internal.item;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Quy đổi một đơn vị tính sang đơn vị cơ sở của mặt hàng, ánh xạ {@code md.uom_conversion} (ADR 0028): 1 {@code uomId} =
 * {@code factor} đơn vị cơ sở. Hệ số không đổi sau khi tạo; đổi hệ số là ngừng dùng dòng cũ và thêm dòng mới.
 */
@Entity
@Table(schema = "md", name = "uom_conversion")
@AuditTrail
public class UomConversion extends TenantEntity {

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "uom_id", nullable = false, updatable = false)
    private UUID uomId;

    @Column(name = "factor", nullable = false, updatable = false, precision = 19, scale = 6)
    private BigDecimal factor;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MasterStatus status;

    /** Dành cho JPA. */
    protected UomConversion() {
        this.itemId = new UUID(0L, 0L);
        this.uomId = new UUID(0L, 0L);
        this.factor = BigDecimal.ONE;
        this.status = MasterStatus.ACTIVE;
    }

    public UomConversion(UUID itemId, UUID uomId, BigDecimal factor) {
        this.itemId = Objects.requireNonNull(itemId, "itemId");
        this.uomId = Objects.requireNonNull(uomId, "uomId");
        this.factor = Objects.requireNonNull(factor, "factor");
        this.status = MasterStatus.ACTIVE;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getUomId() {
        return uomId;
    }

    public BigDecimal getFactor() {
        return factor;
    }

    public MasterStatus getStatus() {
        return status;
    }

    public void changeStatus(MasterStatus newStatus) {
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
