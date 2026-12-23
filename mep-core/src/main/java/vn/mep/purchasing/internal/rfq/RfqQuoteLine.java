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

/** Đơn giá trước thuế một nhà cung cấp báo cho một dòng hỏi giá, ánh xạ {@code pur.rfq_quote_line}. */
@Entity
@Table(schema = "pur", name = "rfq_quote_line")
@AuditTrail
public class RfqQuoteLine extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rfq_supplier_id", nullable = false, updatable = false)
    private RfqSupplier supplier;

    @Column(name = "rfq_line_id", nullable = false, updatable = false)
    private UUID rfqLineId;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;

    /** Dành cho JPA. */
    protected RfqQuoteLine() {
        this.rfqLineId = new UUID(0, 0);
        this.unitPrice = BigDecimal.ZERO;
    }

    RfqQuoteLine(RfqSupplier supplier, UUID rfqLineId, BigDecimal unitPrice) {
        this.supplier = Objects.requireNonNull(supplier, "supplier");
        this.rfqLineId = Objects.requireNonNull(rfqLineId, "rfqLineId");
        this.unitPrice = Amounts.unitPrice(unitPrice);
    }

    void changePrice(BigDecimal price) {
        this.unitPrice = Amounts.unitPrice(price);
    }

    public UUID getRfqLineId() {
        return rfqLineId;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }
}
