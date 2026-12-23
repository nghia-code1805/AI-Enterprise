package vn.mep.purchasing.internal.rfq;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Dòng hỏi giá, ánh xạ {@code pur.rfq_line}: mặt hàng, đơn vị tính, số lượng; không đổi sau khi lập. */
@Entity
@Table(schema = "pur", name = "rfq_line")
@AuditTrail
public class RfqLine extends TenantEntity {

    /** Nội dung một dòng. */
    record Content(UUID itemId, UUID uomId, BigDecimal quantity) {

        Content {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            quantity = Amounts.quantity(quantity);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rfq_id", nullable = false, updatable = false)
    private Rfq rfq;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "uom_id", nullable = false, updatable = false)
    private UUID uomId;

    @Column(name = "quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    /** Dành cho JPA. */
    protected RfqLine() {
        this.itemId = new UUID(0, 0);
        this.uomId = new UUID(0, 0);
        this.quantity = BigDecimal.ZERO;
    }

    RfqLine(Rfq rfq, int lineNo, Content content) {
        this.rfq = Objects.requireNonNull(rfq, "rfq");
        this.lineNo = lineNo;
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.quantity = content.quantity();
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getUomId() {
        return uomId;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }
}
