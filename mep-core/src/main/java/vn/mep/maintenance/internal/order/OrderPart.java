package vn.mep.maintenance.internal.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import vn.mep.maintenance.internal.part.PartInput;
import vn.mep.maintenance.internal.part.PartLine;
import vn.mep.platform.kernel.AuditTrail;

/** Phụ tùng cần của phiếu bảo trì, ánh xạ {@code mnt.order_part}. Số đã xuất chỉ {@link OrderPartLedger} ghi. */
@Entity
@Table(schema = "mnt", name = "order_part")
@AuditTrail
public class OrderPart extends PartLine {

    @Column(name = "maintenance_order_id", nullable = false, updatable = false)
    private UUID maintenanceOrderId;

    @Column(
            name = "issued_quantity",
            nullable = false,
            insertable = false,
            updatable = false,
            precision = 19,
            scale = 4)
    private BigDecimal issuedQuantity = BigDecimal.ZERO;

    @Column(name = "issued_amount", nullable = false, insertable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal issuedAmount = BigDecimal.ZERO;

    /** Dành cho JPA. */
    protected OrderPart() {
        this.maintenanceOrderId = new UUID(0, 0);
    }

    OrderPart(UUID maintenanceOrderId, PartInput input) {
        super(input);
        this.maintenanceOrderId = maintenanceOrderId;
    }

    public UUID getMaintenanceOrderId() {
        return maintenanceOrderId;
    }

    /** Đã xuất trừ đã đảo. */
    public BigDecimal getIssuedQuantity() {
        return issuedQuantity;
    }

    public BigDecimal getIssuedAmount() {
        return issuedAmount;
    }
}
