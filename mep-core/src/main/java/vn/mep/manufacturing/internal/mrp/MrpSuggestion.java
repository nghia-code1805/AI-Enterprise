package vn.mep.manufacturing.internal.mrp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.manufacturing.internal.planning.ProcurementType;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Một đề xuất của MRP, ánh xạ {@code mfg.mrp_suggestion}. {@link MrpRunner} ghi cả bộ bằng JDBC theo lô; thực thể này chỉ để đọc và để
 * đánh dấu đã chuyển đổi.
 */
@Entity
@Table(schema = "mfg", name = "mrp_suggestion")
public class MrpSuggestion extends TenantEntity {

    @Column(name = "mrp_run_id", nullable = false, updatable = false)
    private UUID mrpRunId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private ProcurementType kind;

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "start_date", nullable = false, updatable = false)
    private LocalDate startDate;

    @Column(name = "need_date", nullable = false, updatable = false)
    private LocalDate needDate;

    @Column(name = "late", nullable = false, updatable = false)
    private boolean late;

    @Column(name = "plan_demand", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal planDemand;

    @Column(name = "order_demand", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal orderDemand;

    @Column(name = "dependent_demand", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal dependentDemand;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private SuggestionStatus status;

    @Column(name = "document_type", length = 50)
    private @Nullable String documentType;

    @Column(name = "document_id")
    private @Nullable UUID documentId;

    /** Dành cho JPA. */
    protected MrpSuggestion() {
        this.mrpRunId = new UUID(0L, 0L);
        this.kind = ProcurementType.BUY;
        this.itemId = new UUID(0L, 0L);
        this.quantity = BigDecimal.ZERO;
        this.startDate = LocalDate.EPOCH;
        this.needDate = LocalDate.EPOCH;
        this.planDemand = BigDecimal.ZERO;
        this.orderDemand = BigDecimal.ZERO;
        this.dependentDemand = BigDecimal.ZERO;
        this.status = SuggestionStatus.OPEN;
    }

    void convertedTo(String type, UUID id) {
        this.status = SuggestionStatus.CONVERTED;
        this.documentType = type;
        this.documentId = id;
    }

    public UUID getMrpRunId() {
        return mrpRunId;
    }

    public ProcurementType getKind() {
        return kind;
    }

    public UUID getItemId() {
        return itemId;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public LocalDate getNeedDate() {
        return needDate;
    }

    public boolean isLate() {
        return late;
    }

    public BigDecimal getPlanDemand() {
        return planDemand;
    }

    public BigDecimal getOrderDemand() {
        return orderDemand;
    }

    public BigDecimal getDependentDemand() {
        return dependentDemand;
    }

    public SuggestionStatus getStatus() {
        return status;
    }

    public @Nullable String getDocumentType() {
        return documentType;
    }

    public @Nullable UUID getDocumentId() {
        return documentId;
    }
}
