package vn.mep.sales.internal.pricelist;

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

/** Dòng bảng giá, ánh xạ {@code sal.price_list_line}: mặt hàng, đơn vị tính, đơn giá bán trước thuế (VND, scale 4). */
@Entity
@Table(schema = "sal", name = "price_list_line")
@AuditTrail
public class PriceListLine extends TenantEntity {

    /** Nội dung một dòng. */
    record Content(UUID itemId, UUID uomId, BigDecimal unitPrice) {

        Content {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            unitPrice = Amounts.unitPrice(unitPrice);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "price_list_id", nullable = false, updatable = false)
    private PriceList priceList;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "uom_id", nullable = false)
    private UUID uomId;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;

    protected PriceListLine() {
        this.itemId = new UUID(0, 0);
        this.uomId = new UUID(0, 0);
        this.unitPrice = BigDecimal.ZERO;
    }

    PriceListLine(PriceList priceList, int lineNo, Content content) {
        this();
        this.priceList = Objects.requireNonNull(priceList, "priceList");
        this.lineNo = lineNo;
        change(content);
    }

    void change(Content content) {
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.unitPrice = content.unitPrice();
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

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }
}
