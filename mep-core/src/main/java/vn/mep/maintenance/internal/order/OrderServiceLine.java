package vn.mep.maintenance.internal.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;
import vn.mep.purchasing.PurchasingApi.ServiceInvoiceLine;

/** Dòng hóa đơn dịch vụ gắn vào phiếu bảo trì, ánh xạ {@code mnt.order_service}; số tiền chép từ hóa đơn đã ghi sổ nên không đổi nữa. */
@Entity
@Table(schema = "mnt", name = "order_service")
@DynamicUpdate
@AuditTrail
public class OrderServiceLine extends TenantEntity {

    @Column(name = "maintenance_order_id", nullable = false, updatable = false)
    private UUID maintenanceOrderId;

    @Column(name = "invoice_line_id", nullable = false, updatable = false)
    private UUID invoiceLineId;

    @Column(name = "invoice_doc_no", nullable = false, updatable = false, length = 30)
    private String invoiceDocNo;

    @Column(name = "invoice_line_no", nullable = false, updatable = false)
    private int invoiceLineNo;

    @Column(name = "invoice_doc_date", nullable = false, updatable = false)
    private LocalDate invoiceDocDate;

    @Column(name = "description", nullable = false, updatable = false, length = 500)
    private String description;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "removed_at")
    private @Nullable Instant removedAt;

    @Column(name = "removed_by")
    private @Nullable UUID removedBy;

    @Column(name = "remove_reason", length = 500)
    private @Nullable String removeReason;

    /** Dành cho JPA. */
    protected OrderServiceLine() {
        this.maintenanceOrderId = new UUID(0, 0);
        this.invoiceLineId = new UUID(0, 0);
        this.invoiceDocNo = "";
        this.invoiceDocDate = LocalDate.EPOCH;
        this.description = "";
        this.amount = BigDecimal.ZERO;
    }

    OrderServiceLine(UUID maintenanceOrderId, ServiceInvoiceLine line) {
        this.maintenanceOrderId = maintenanceOrderId;
        this.invoiceLineId = line.lineId();
        this.invoiceDocNo = line.docNo();
        this.invoiceLineNo = line.lineNo();
        this.invoiceDocDate = line.docDate();
        this.description = line.description();
        this.amount = line.amount();
    }

    void remove(UUID by, Instant at, String reason) {
        this.removedBy = by;
        this.removedAt = at;
        this.removeReason = reason;
    }

    public UUID getMaintenanceOrderId() {
        return maintenanceOrderId;
    }

    public UUID getInvoiceLineId() {
        return invoiceLineId;
    }

    public String getInvoiceDocNo() {
        return invoiceDocNo;
    }

    public int getInvoiceLineNo() {
        return invoiceLineNo;
    }

    public LocalDate getInvoiceDocDate() {
        return invoiceDocDate;
    }

    public String getDescription() {
        return description;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public @Nullable Instant getRemovedAt() {
        return removedAt;
    }

    public @Nullable String getRemoveReason() {
        return removeReason;
    }
}
