package vn.mep.manufacturing.internal.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Công đoạn của lệnh, ánh xạ {@code mfg.production_order_operation}, chép từ quy trình hiệu lực lúc lập: giờ chuẩn và đơn giá khoán cho
 * một sản phẩm. Số đạt, số hỏng ghi khi duyệt phiếu báo công đoạn ({@link OperationOutput}), không qua thực thể này.
 */
@Entity
@Table(schema = "mfg", name = "production_order_operation")
@AuditTrail
public class ProductionOrderOperation extends TenantEntity implements DocumentLine {

    /** Nội dung một công đoạn. */
    record Content(
            String name, UUID workCenterId, BigDecimal machineHours, BigDecimal laborHours, BigDecimal pieceRate) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "production_order_id", nullable = false, updatable = false)
    private ProductionOrder productionOrder;

    @Column(name = "op_no", nullable = false, updatable = false)
    private int opNo;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "work_center_id", nullable = false)
    private UUID workCenterId;

    @Column(name = "machine_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal machineHours;

    @Column(name = "labor_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal laborHours;

    @Column(name = "piece_rate", nullable = false, precision = 19, scale = 4)
    private BigDecimal pieceRate;

    @Column(name = "good_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal goodQuantity;

    @Column(name = "rejected_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal rejectedQuantity;

    /** Dành cho JPA. */
    protected ProductionOrderOperation() {
        this.name = "";
        this.workCenterId = new UUID(0, 0);
        this.machineHours = BigDecimal.ZERO;
        this.laborHours = BigDecimal.ZERO;
        this.pieceRate = BigDecimal.ZERO;
        this.goodQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.rejectedQuantity = Amounts.quantity(BigDecimal.ZERO);
    }

    ProductionOrderOperation(ProductionOrder productionOrder, int opNo, Content content) {
        this();
        this.productionOrder = Objects.requireNonNull(productionOrder, "productionOrder");
        this.opNo = opNo;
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
        this.name = content.name();
        this.workCenterId = content.workCenterId();
        this.machineHours = content.machineHours();
        this.laborHours = content.laborHours();
        this.pieceRate = content.pieceRate();
    }

    Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("opNo", opNo);
        content.put("name", name);
        content.put("workCenterId", workCenterId);
        content.put("machineHours", machineHours);
        content.put("laborHours", laborHours);
        content.put("pieceRate", pieceRate);
        return content;
    }

    public int getOpNo() {
        return opNo;
    }

    public String getName() {
        return name;
    }

    public UUID getWorkCenterId() {
        return workCenterId;
    }

    public BigDecimal getMachineHours() {
        return machineHours;
    }

    public BigDecimal getLaborHours() {
        return laborHours;
    }

    public BigDecimal getPieceRate() {
        return pieceRate;
    }
}
