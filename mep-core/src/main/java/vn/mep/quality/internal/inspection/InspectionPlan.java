package vn.mep.quality.internal.inspection;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.TenantEntity;
import vn.mep.quality.internal.QualityErrorCode;

/**
 * Một phiên bản tiêu chuẩn kiểm tra của (mặt hàng, khâu), ánh xạ {@code qms.inspection_plan}. Mỗi cặp nhiều nhất một bản đang dùng, đưa bản
 * mới vào dùng thì bản cũ ngừng.
 */
@Entity
@Table(schema = "qms", name = "inspection_plan")
@AuditTrail
public class InspectionPlan extends TenantEntity {

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "stage", nullable = false, updatable = false)
    private InspectionStage stage;

    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @Column(name = "sample_size", nullable = false, precision = 19, scale = 4)
    private BigDecimal sampleSize;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private PlanStatus status;

    @Column(name = "note")
    private @Nullable String note;

    @OneToMany(mappedBy = "plan", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<InspectionPlanCriterion> criteria = new ArrayList<>();

    /** Dành cho JPA. */
    protected InspectionPlan() {
        this.itemId = new UUID(0L, 0L);
        this.stage = InspectionStage.IQC;
        this.sampleSize = BigDecimal.ONE;
        this.status = PlanStatus.DRAFT;
    }

    InspectionPlan(
            UUID itemId,
            InspectionStage stage,
            int versionNo,
            BigDecimal sampleSize,
            @Nullable String note,
            List<Criterion> criteria) {
        this();
        this.itemId = Objects.requireNonNull(itemId, "itemId");
        this.stage = Objects.requireNonNull(stage, "stage");
        this.versionNo = versionNo;
        change(sampleSize, note, criteria);
    }

    /** Sửa bản nháp, thay cả bộ chỉ tiêu theo vị trí. */
    final void change(BigDecimal newSampleSize, @Nullable String newNote, List<Criterion> newCriteria) {
        requireDraft();
        this.sampleSize = newSampleSize;
        this.note = newNote;
        List<InspectionPlanCriterion> current = new ArrayList<>(sortedCriteria());
        for (int i = 0; i < newCriteria.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newCriteria.get(i));
            } else {
                criteria.add(new InspectionPlanCriterion(this, i + 1, newCriteria.get(i)));
            }
        }
        for (int i = newCriteria.size(); i < current.size(); i++) {
            criteria.remove(current.get(i));
        }
    }

    final void requireDraft() {
        if (status != PlanStatus.DRAFT) {
            throw new BusinessException(
                    QualityErrorCode.PLAN_INVALID_STATE,
                    "Bản " + versionNo + " của tiêu chuẩn đã đưa vào dùng, nội dung đã khóa. Lập bản mới để đổi.");
        }
    }

    void activate() {
        requireDraft();
        this.status = PlanStatus.ACTIVE;
    }

    void deactivate() {
        if (status != PlanStatus.ACTIVE) {
            throw new BusinessException(
                    QualityErrorCode.PLAN_INVALID_STATE, "Bản " + versionNo + " của tiêu chuẩn không đang dùng.");
        }
        this.status = PlanStatus.INACTIVE;
    }

    public List<InspectionPlanCriterion> sortedCriteria() {
        List<InspectionPlanCriterion> sorted = new ArrayList<>(criteria);
        sorted.sort(Comparator.comparingInt(InspectionPlanCriterion::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    public UUID getItemId() {
        return itemId;
    }

    public InspectionStage getStage() {
        return stage;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public BigDecimal getSampleSize() {
        return sampleSize;
    }

    public PlanStatus getStatus() {
        return status;
    }

    public @Nullable String getNote() {
        return note;
    }
}
