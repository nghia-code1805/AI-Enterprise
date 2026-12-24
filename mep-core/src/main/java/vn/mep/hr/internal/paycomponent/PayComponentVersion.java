package vn.mep.hr.internal.paycomponent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Phiên bản theo ngày hiệu lực của một khoản lương, ánh xạ {@code hr.pay_component_version}. Bản hiệu lực ở một ngày là bản {@code ACTIVE} có ngày
 * hiệu lực lớn nhất không sau ngày đó; đưa vào dùng rồi thì nội dung khóa.
 */
@Entity
@Table(schema = "hr", name = "pay_component_version")
@AuditTrail
public class PayComponentVersion extends TenantEntity {

    /** Nội dung đã kiểm của một phiên bản; ý nghĩa từng trường ở {@link PayRule}. */
    public record Content(
            LocalDate effectiveFrom,
            String formula,
            @Nullable TaxTreatment taxTreatment,
            @Nullable String exemptParam,
            @Nullable BigDecimal exemptAmount,
            boolean insurable,
            boolean overtimeBase,
            @Nullable String accountCode) {}

    @Column(name = "component_id", nullable = false, updatable = false)
    private UUID componentId;

    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private PayVersionStatus status;

    @Column(name = "formula", nullable = false, length = Formula.MAX_LENGTH)
    private String formula;

    @Enumerated(EnumType.STRING)
    @Column(name = "tax_treatment")
    private @Nullable TaxTreatment taxTreatment;

    @Column(name = "exempt_param", length = 100)
    private @Nullable String exemptParam;

    @Column(name = "exempt_amount", precision = 19, scale = 0)
    private @Nullable BigDecimal exemptAmount;

    @Column(name = "insurable", nullable = false)
    private boolean insurable;

    @Column(name = "overtime_base", nullable = false)
    private boolean overtimeBase;

    @Column(name = "account_code", length = 20)
    private @Nullable String accountCode;

    /** Dành cho JPA. */
    protected PayComponentVersion() {
        this.componentId = new UUID(0L, 0L);
        this.effectiveFrom = LocalDate.EPOCH;
        this.status = PayVersionStatus.DRAFT;
        this.formula = "";
    }

    PayComponentVersion(UUID componentId, int versionNo, Content content) {
        this();
        this.componentId = Objects.requireNonNull(componentId, "componentId");
        this.versionNo = versionNo;
        change(content);
    }

    final void change(Content content) {
        requireDraft();
        BigDecimal exempt = content.exemptAmount();
        this.effectiveFrom = content.effectiveFrom();
        this.formula = content.formula();
        this.taxTreatment = content.taxTreatment();
        this.exemptParam = content.exemptParam();
        this.exemptAmount = exempt == null ? null : Amounts.vnd(exempt);
        this.insurable = content.insurable();
        this.overtimeBase = content.overtimeBase();
        this.accountCode = content.accountCode();
    }

    final void requireDraft() {
        if (status != PayVersionStatus.DRAFT) {
            throw new BusinessException(
                    HrErrorCode.PAY_COMPONENT_INVALID_STATE,
                    "Phiên bản " + versionNo + " đã đưa vào dùng, nội dung đã khóa. Lập phiên bản mới để đổi.");
        }
    }

    void activate() {
        requireDraft();
        this.status = PayVersionStatus.ACTIVE;
    }

    void deactivate() {
        if (status != PayVersionStatus.ACTIVE) {
            throw new BusinessException(
                    HrErrorCode.PAY_COMPONENT_INVALID_STATE,
                    "Phiên bản " + versionNo + " không ở trạng thái đang dùng.");
        }
        this.status = PayVersionStatus.INACTIVE;
    }

    PayRule rule(PayComponent component) {
        return new PayRule(
                component.getCode(),
                component.getName(),
                component.getKind(),
                component.getAppliesTo(),
                Formula.parse(formula),
                taxTreatment,
                exemptParam,
                exemptAmount,
                insurable,
                overtimeBase,
                accountCode);
    }

    public Content content() {
        return new Content(
                effectiveFrom, formula, taxTreatment, exemptParam, exemptAmount, insurable, overtimeBase, accountCode);
    }

    public UUID getComponentId() {
        return componentId;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public PayVersionStatus getStatus() {
        return status;
    }
}
