package vn.mep.manufacturing.internal.shopfloor;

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
 * Dòng của {@link OperationReport}, ánh xạ {@code mfg.operation_report_line}: một công đoạn của một lệnh và một nhân viên. Đơn giá khoán chép
 * từ công đoạn lúc lập; tiền khoán là số đạt nhân đơn giá. Chỉ đổi qua {@link OperationReport#change}.
 */
@Entity
@Table(schema = "mfg", name = "operation_report_line")
@AuditTrail
public class OperationReportLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng. */
    record Content(
            UUID productionOrderId,
            UUID operationId,
            UUID employeeId,
            BigDecimal machineHours,
            BigDecimal laborHours,
            BigDecimal goodQuantity,
            BigDecimal rejectedQuantity,
            BigDecimal pieceRate) {}

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "operation_report_id", nullable = false, updatable = false)
    private OperationReport operationReport;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "production_order_id", nullable = false)
    private UUID productionOrderId;

    @Column(name = "production_order_operation_id", nullable = false)
    private UUID operationId;

    @Column(name = "employee_id", nullable = false)
    private UUID employeeId;

    @Column(name = "machine_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal machineHours;

    @Column(name = "labor_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal laborHours;

    @Column(name = "good_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal goodQuantity;

    @Column(name = "rejected_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal rejectedQuantity;

    @Column(name = "piece_rate", nullable = false, precision = 19, scale = 4)
    private BigDecimal pieceRate;

    @Column(name = "piece_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal pieceAmount;

    /** Dành cho JPA. */
    protected OperationReportLine() {
        this.productionOrderId = new UUID(0, 0);
        this.operationId = new UUID(0, 0);
        this.employeeId = new UUID(0, 0);
        this.machineHours = BigDecimal.ZERO;
        this.laborHours = BigDecimal.ZERO;
        this.goodQuantity = BigDecimal.ZERO;
        this.rejectedQuantity = BigDecimal.ZERO;
        this.pieceRate = BigDecimal.ZERO;
        this.pieceAmount = BigDecimal.ZERO;
    }

    OperationReportLine(OperationReport operationReport, int lineNo, Content content) {
        this();
        this.operationReport = Objects.requireNonNull(operationReport, "operationReport");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return OperationReport.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return operationReport.requireId();
    }

    final void change(Content content) {
        this.productionOrderId = content.productionOrderId();
        this.operationId = content.operationId();
        this.employeeId = content.employeeId();
        this.machineHours = Amounts.quantity(content.machineHours());
        this.laborHours = Amounts.quantity(content.laborHours());
        this.goodQuantity = Amounts.quantity(content.goodQuantity());
        this.rejectedQuantity = Amounts.quantity(content.rejectedQuantity());
        this.pieceRate = Amounts.unitPrice(content.pieceRate());
        this.pieceAmount = Amounts.lineAmount(goodQuantity, pieceRate);
    }

    Content content() {
        return new Content(
                productionOrderId,
                operationId,
                employeeId,
                machineHours,
                laborHours,
                goodQuantity,
                rejectedQuantity,
                pieceRate);
    }

    /** Nội dung của dòng trong mã băm của phiếu. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("productionOrderId", productionOrderId);
        content.put("operationId", operationId);
        content.put("employeeId", employeeId);
        content.put("machineHours", machineHours);
        content.put("laborHours", laborHours);
        content.put("goodQuantity", goodQuantity);
        content.put("rejectedQuantity", rejectedQuantity);
        content.put("pieceRate", pieceRate);
        content.put("pieceAmount", pieceAmount);
        return content;
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getProductionOrderId() {
        return productionOrderId;
    }

    public UUID getOperationId() {
        return operationId;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public BigDecimal getMachineHours() {
        return machineHours;
    }

    public BigDecimal getLaborHours() {
        return laborHours;
    }

    public BigDecimal getGoodQuantity() {
        return goodQuantity;
    }

    public BigDecimal getRejectedQuantity() {
        return rejectedQuantity;
    }

    public BigDecimal getPieceRate() {
        return pieceRate;
    }

    public BigDecimal getPieceAmount() {
        return pieceAmount;
    }
}
