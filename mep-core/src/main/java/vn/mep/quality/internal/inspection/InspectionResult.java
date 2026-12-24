package vn.mep.quality.internal.inspection;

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
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Kết quả một chỉ tiêu, ánh xạ {@code qms.inspection_result}: chỉ tiêu chép lúc lập phiếu, nên tiêu chuẩn đổi sau không ảnh hưởng. */
@Entity
@Table(schema = "qms", name = "inspection_result")
@AuditTrail
public class InspectionResult extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "inspection_id", nullable = false, updatable = false)
    private Inspection inspection;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "name", nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false)
    private CriterionKind kind;

    @Column(name = "lower_limit", precision = 19, scale = 4)
    private @Nullable BigDecimal lowerLimit;

    @Column(name = "upper_limit", precision = 19, scale = 4)
    private @Nullable BigDecimal upperLimit;

    @Column(name = "measured_value", precision = 19, scale = 4)
    private @Nullable BigDecimal measuredValue;

    @Column(name = "passed")
    private @Nullable Boolean passed;

    @Column(name = "note")
    private @Nullable String note;

    /** Dành cho JPA. */
    protected InspectionResult() {
        this.name = "";
        this.kind = CriterionKind.PASS_FAIL;
    }

    InspectionResult(Inspection inspection, int lineNo, Criterion criterion) {
        this.inspection = Objects.requireNonNull(inspection, "inspection");
        this.lineNo = lineNo;
        this.name = criterion.name();
        this.kind = criterion.kind();
        this.lowerLimit = criterion.lowerLimit();
        this.upperLimit = criterion.upperLimit();
    }

    /** Chỉ tiêu đo: hệ thống xét theo ngưỡng; chỉ tiêu đạt/không đạt: theo người kiểm. */
    void record(@Nullable BigDecimal newMeasuredValue, @Nullable Boolean judgedPassed, @Nullable String newNote) {
        this.measuredValue = newMeasuredValue;
        this.passed = kind == CriterionKind.PASS_FAIL
                ? judgedPassed
                : newMeasuredValue == null ? null : (Boolean) criterion().within(newMeasuredValue);
        this.note = newNote;
    }

    public Criterion criterion() {
        return new Criterion(name, kind, lowerLimit, upperLimit);
    }

    public int getLineNo() {
        return lineNo;
    }

    public @Nullable BigDecimal getMeasuredValue() {
        return measuredValue;
    }

    /** Trống khi chưa kiểm. */
    public @Nullable Boolean getPassed() {
        return passed;
    }

    public @Nullable String getNote() {
        return note;
    }
}
