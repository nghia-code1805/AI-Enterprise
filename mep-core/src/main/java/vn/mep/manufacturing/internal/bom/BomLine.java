package vn.mep.manufacturing.internal.bom;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Dòng BOM, ánh xạ {@code mfg.bom_line}: số lượng cho {@code outputQuantity} sản phẩm của BOM. */
@Entity
@Table(schema = "mfg", name = "bom_line")
@AuditTrail
public class BomLine extends TenantEntity {

    /**
     * Nội dung một dòng.
     *
     * @param baseQuantity       số lượng theo đơn vị cơ sở của mặt hàng
     * @param scrapPercent       hao hụt cộng thêm vào nhu cầu (phần trăm); 0 với dòng phế liệu
     * @param estimatedUnitValue giá ước tính của phế liệu (VND cho một đơn vị cơ sở); trống với dòng vật tư
     */
    record Content(
            BomLineKind kind,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            BigDecimal scrapPercent,
            @Nullable BigDecimal estimatedUnitValue) {}

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bom_id", nullable = false, updatable = false)
    private Bom bom;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false)
    private BomLineKind kind;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "uom_id", nullable = false)
    private UUID uomId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "base_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal baseQuantity;

    @Column(name = "scrap_percent", nullable = false, precision = 7, scale = 4)
    private BigDecimal scrapPercent;

    @Column(name = "estimated_unit_value", precision = 19, scale = 4)
    private @Nullable BigDecimal estimatedUnitValue;

    /** Dành cho JPA. */
    protected BomLine() {
        this.kind = BomLineKind.MATERIAL;
        this.itemId = new UUID(0L, 0L);
        this.uomId = new UUID(0L, 0L);
        this.quantity = BigDecimal.ZERO;
        this.baseQuantity = BigDecimal.ZERO;
        this.scrapPercent = BigDecimal.ZERO;
    }

    BomLine(Bom bom, int lineNo, Content content) {
        this();
        this.bom = Objects.requireNonNull(bom, "bom");
        this.lineNo = lineNo;
        change(content);
    }

    void change(Content content) {
        this.kind = content.kind();
        this.itemId = content.itemId();
        this.uomId = content.uomId();
        this.quantity = content.quantity();
        this.baseQuantity = content.baseQuantity();
        this.scrapPercent = content.scrapPercent();
        this.estimatedUnitValue = content.estimatedUnitValue();
    }

    /** Nhu cầu của dòng này để làm {@code orderQuantity} sản phẩm; xem {@link #required}. */
    public BigDecimal requiredFor(BigDecimal orderQuantity) {
        return required(orderQuantity, bom.getOutputQuantity(), baseQuantity, scrapPercent);
    }

    /** Số lượng làm × số của BOM × (1 + hao hụt) / số sản phẩm của BOM, làm tròn một lần ở scale số lượng. */
    public static BigDecimal required(
            BigDecimal orderQuantity, BigDecimal outputQuantity, BigDecimal baseQuantity, BigDecimal scrapPercent) {
        return Amounts.divide(
                orderQuantity.multiply(baseQuantity).multiply(HUNDRED.add(scrapPercent)),
                outputQuantity.multiply(HUNDRED),
                Amounts.QUANTITY_SCALE);
    }

    public int getLineNo() {
        return lineNo;
    }

    public BomLineKind getKind() {
        return kind;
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

    public BigDecimal getBaseQuantity() {
        return baseQuantity;
    }

    public BigDecimal getScrapPercent() {
        return scrapPercent;
    }

    public @Nullable BigDecimal getEstimatedUnitValue() {
        return estimatedUnitValue;
    }
}
