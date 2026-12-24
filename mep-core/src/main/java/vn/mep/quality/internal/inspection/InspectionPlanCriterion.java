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

/** Chỉ tiêu của tiêu chuẩn, ánh xạ {@code qms.inspection_plan_criterion}. */
@Entity
@Table(schema = "qms", name = "inspection_plan_criterion")
@AuditTrail
public class InspectionPlanCriterion extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "inspection_plan_id", nullable = false, updatable = false)
    private InspectionPlan plan;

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

    /** Dành cho JPA. */
    protected InspectionPlanCriterion() {
        this.name = "";
        this.kind = CriterionKind.PASS_FAIL;
    }

    InspectionPlanCriterion(InspectionPlan plan, int lineNo, Criterion content) {
        this();
        this.plan = Objects.requireNonNull(plan, "plan");
        this.lineNo = lineNo;
        change(content);
    }

    final void change(Criterion content) {
        this.name = content.name();
        this.kind = content.kind();
        this.lowerLimit = content.lowerLimit();
        this.upperLimit = content.upperLimit();
    }

    public int getLineNo() {
        return lineNo;
    }

    public Criterion content() {
        return new Criterion(name, kind, lowerLimit, upperLimit);
    }
}
