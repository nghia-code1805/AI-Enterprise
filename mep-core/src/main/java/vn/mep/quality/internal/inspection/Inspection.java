package vn.mep.quality.internal.inspection;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.TenantEntity;
import vn.mep.quality.internal.QualityErrorCode;

/**
 * Phiếu kiểm tra, ánh xạ {@code qms.inspection}. Không phải chứng từ (ADR 0055): nháp rồi kết luận, kết luận xong thì khóa; muốn đổi thì lập
 * phiếu mới cho cùng dòng, lần kết luận sau cùng có hiệu lực. Số đạt và không đạt theo đơn vị của dòng phiếu nhập, để so đúng từng số với
 * dòng đó mà không qua quy đổi.
 */
@Entity
@Table(schema = "qms", name = "inspection")
@AuditTrail
public class Inspection extends TenantEntity {

    /** Nơi hàng được kiểm: dòng phiếu nhập, hoặc công đoạn của lệnh. */
    record Source(
            @Nullable UUID stockMoveId,
            @Nullable UUID stockMoveLineId,
            @Nullable UUID productionOrderId,
            @Nullable UUID operationId) {}

    /** Số ghi trên phiếu; số mẫu theo đơn vị cơ sở. */
    record Quantities(BigDecimal sampled, BigDecimal accepted, BigDecimal rejected) {}

    @Enumerated(EnumType.STRING)
    @Column(name = "stage", nullable = false, updatable = false)
    private InspectionStage stage;

    @Column(name = "inspection_plan_id", nullable = false, updatable = false)
    private UUID inspectionPlanId;

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "uom_id", nullable = false, updatable = false)
    private UUID uomId;

    @Column(name = "stock_move_id", updatable = false)
    private @Nullable UUID stockMoveId;

    @Column(name = "stock_move_line_id", updatable = false)
    private @Nullable UUID stockMoveLineId;

    @Column(name = "production_order_id", updatable = false)
    private @Nullable UUID productionOrderId;

    @Column(name = "operation_id", updatable = false)
    private @Nullable UUID operationId;

    @Column(name = "inspected_on", nullable = false)
    private LocalDate inspectedOn;

    @Column(name = "sample_size", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal sampleSize;

    @Column(name = "sampled_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal sampledQuantity;

    @Column(name = "accepted_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal acceptedQuantity;

    @Column(name = "rejected_quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal rejectedQuantity;

    @Column(name = "note")
    private @Nullable String note;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private InspectionStatus status;

    @Column(name = "concluded_at")
    private @Nullable Instant concludedAt;

    @Column(name = "concluded_by")
    private @Nullable UUID concludedBy;

    @OneToMany(mappedBy = "inspection", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<InspectionResult> results = new ArrayList<>();

    /** Dành cho JPA. */
    protected Inspection() {
        this.stage = InspectionStage.IQC;
        this.inspectionPlanId = new UUID(0L, 0L);
        this.itemId = new UUID(0L, 0L);
        this.uomId = new UUID(0L, 0L);
        this.inspectedOn = LocalDate.EPOCH;
        this.sampleSize = BigDecimal.ONE;
        this.sampledQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.acceptedQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.rejectedQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.status = InspectionStatus.DRAFT;
    }

    Inspection(InspectionPlan plan, UUID uomId, Source source, LocalDate inspectedOn) {
        this();
        this.stage = plan.getStage();
        this.inspectionPlanId = plan.requireId();
        this.itemId = plan.getItemId();
        this.uomId = Objects.requireNonNull(uomId, "uomId");
        this.stockMoveId = source.stockMoveId();
        this.stockMoveLineId = source.stockMoveLineId();
        this.productionOrderId = source.productionOrderId();
        this.operationId = source.operationId();
        this.inspectedOn = inspectedOn;
        this.sampleSize = plan.getSampleSize();
        for (InspectionPlanCriterion criterion : plan.sortedCriteria()) {
            results.add(new InspectionResult(this, criterion.getLineNo(), criterion.content()));
        }
    }

    final void requireDraft() {
        if (status != InspectionStatus.DRAFT) {
            throw new BusinessException(
                    QualityErrorCode.INSPECTION_CONCLUDED,
                    "Phiếu kiểm tra đã kết luận, không đổi được. Cần kiểm lại thì lập phiếu mới.");
        }
    }

    void change(LocalDate newInspectedOn, Quantities quantities, @Nullable String newNote) {
        requireDraft();
        this.inspectedOn = newInspectedOn;
        this.sampledQuantity = Amounts.quantity(quantities.sampled());
        this.acceptedQuantity = Amounts.quantity(quantities.accepted());
        this.rejectedQuantity = Amounts.quantity(quantities.rejected());
        this.note = newNote;
    }

    void conclude(Instant at, UUID by) {
        requireDraft();
        this.status = InspectionStatus.CONCLUDED;
        this.concludedAt = at;
        this.concludedBy = by;
    }

    public List<InspectionResult> sortedResults() {
        List<InspectionResult> sorted = new ArrayList<>(results);
        sorted.sort(Comparator.comparingInt(InspectionResult::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /** Số đạt cộng số không đạt. */
    public BigDecimal totalQuantity() {
        return acceptedQuantity.add(rejectedQuantity);
    }

    public InspectionStage getStage() {
        return stage;
    }

    public UUID getInspectionPlanId() {
        return inspectionPlanId;
    }

    public UUID getItemId() {
        return itemId;
    }

    public UUID getUomId() {
        return uomId;
    }

    public @Nullable UUID getStockMoveId() {
        return stockMoveId;
    }

    public @Nullable UUID getStockMoveLineId() {
        return stockMoveLineId;
    }

    public @Nullable UUID getProductionOrderId() {
        return productionOrderId;
    }

    public @Nullable UUID getOperationId() {
        return operationId;
    }

    public LocalDate getInspectedOn() {
        return inspectedOn;
    }

    public BigDecimal getSampleSize() {
        return sampleSize;
    }

    public BigDecimal getSampledQuantity() {
        return sampledQuantity;
    }

    public BigDecimal getAcceptedQuantity() {
        return acceptedQuantity;
    }

    public BigDecimal getRejectedQuantity() {
        return rejectedQuantity;
    }

    public @Nullable String getNote() {
        return note;
    }

    public InspectionStatus getStatus() {
        return status;
    }

    public @Nullable Instant getConcludedAt() {
        return concludedAt;
    }

    public @Nullable UUID getConcludedBy() {
        return concludedBy;
    }
}
