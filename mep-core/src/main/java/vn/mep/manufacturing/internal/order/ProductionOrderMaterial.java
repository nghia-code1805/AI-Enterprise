package vn.mep.manufacturing.internal.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng định mức của lệnh, ánh xạ {@code mfg.production_order_material}: vật tư phải xuất hoặc phế liệu dự kiến thu hồi, số lượng cho cả
 * lệnh theo đơn vị cơ sở. Số và giá trị đã xuất, đã trả không ghi qua thực thể này ({@code updatable = false}): phiếu kho ghi bằng JDBC
 * dưới khóa của lệnh ({@link OrderCounters}).
 */
@Entity
@Table(schema = "mfg", name = "production_order_material")
@AuditTrail
public class ProductionOrderMaterial extends TenantEntity implements DocumentLine {

    /**
     * Nội dung một dòng.
     *
     * @param requiredQuantity   định mức cho cả lệnh, gồm hao hụt (đơn vị cơ sở)
     * @param estimatedUnitValue giá ước tính của phế liệu (VND cho một đơn vị cơ sở); trống với dòng vật tư
     */
    record Content(
            BomLineKind kind,
            UUID itemId,
            BigDecimal requiredQuantity,
            @Nullable BigDecimal estimatedUnitValue) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "production_order_id", nullable = false, updatable = false)
    private ProductionOrder productionOrder;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false)
    private BomLineKind kind;

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "required_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal requiredQuantity;

    @Column(name = "estimated_unit_value", precision = 19, scale = 4)
    private @Nullable BigDecimal estimatedUnitValue;

    @Column(name = "issued_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal issuedQuantity;

    @Column(name = "issued_amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal issuedAmount;

    @Column(name = "returned_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal returnedQuantity;

    @Column(name = "returned_amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal returnedAmount;

    /** Dành cho JPA. */
    protected ProductionOrderMaterial() {
        this.kind = BomLineKind.MATERIAL;
        this.itemId = new UUID(0, 0);
        this.requiredQuantity = BigDecimal.ZERO;
        this.issuedQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.issuedAmount = BigDecimal.ZERO;
        this.returnedQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.returnedAmount = BigDecimal.ZERO;
    }

    ProductionOrderMaterial(ProductionOrder productionOrder, int lineNo, Content content) {
        this();
        this.productionOrder = Objects.requireNonNull(productionOrder, "productionOrder");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return ProductionOrder.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return productionOrder.requireId();
    }

    final void change(Content content) {
        this.kind = content.kind();
        this.itemId = content.itemId();
        this.requiredQuantity = content.requiredQuantity();
        this.estimatedUnitValue = content.estimatedUnitValue();
    }

    Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("kind", kind.name());
        content.put("itemId", itemId);
        content.put("requiredQuantity", requiredQuantity);
        content.put("estimatedUnitValue", estimatedUnitValue);
        return content;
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

    public BigDecimal getRequiredQuantity() {
        return requiredQuantity;
    }

    public @Nullable BigDecimal getEstimatedUnitValue() {
        return estimatedUnitValue;
    }
}
