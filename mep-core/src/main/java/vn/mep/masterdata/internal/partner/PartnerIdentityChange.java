package vn.mep.masterdata.internal.partner;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Đề nghị sửa tên, mã số thuế của khách hàng hoặc nhà cung cấp đã duyệt (ADR 0069), cùng khuôn với {@link CustomerCreditLimitChange}: người
 * đề nghị là {@code createdBy}, người khác duyệt hoặc từ chối, người đề nghị tự hủy. Đối tác chỉ đổi khi duyệt, do service làm cùng
 * transaction.
 */
@Entity
@Table(schema = "md", name = "partner_identity_change")
@AuditTrail
public class PartnerIdentityChange extends TenantEntity {

    @Column(name = "customer_id", updatable = false)
    private @Nullable UUID customerId;

    @Column(name = "supplier_id", updatable = false)
    private @Nullable UUID supplierId;

    @Column(name = "previous_name", nullable = false, updatable = false, length = 200)
    private String previousName;

    @Column(name = "previous_tax_code", updatable = false, length = 20)
    private @Nullable String previousTaxCode;

    @Column(name = "requested_name", nullable = false, updatable = false, length = 200)
    private String requestedName;

    @Column(name = "requested_tax_code", updatable = false, length = 20)
    private @Nullable String requestedTaxCode;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private IdentityChangeStatus status = IdentityChangeStatus.PENDING;

    @Column(name = "decided_by")
    private @Nullable UUID decidedBy;

    @Column(name = "decided_at")
    private @Nullable Instant decidedAt;

    @Column(name = "decision_note", length = 500)
    private @Nullable String decisionNote;

    /** Dành cho JPA. */
    protected PartnerIdentityChange() {
        this.previousName = "";
        this.requestedName = "";
        this.reason = "";
    }

    PartnerIdentityChange(
            PartnerKind kind, Partner partner, String requestedName, @Nullable String requestedTaxCode, String reason) {
        if (kind == PartnerKind.CUSTOMER) {
            this.customerId = partner.requireId();
        } else {
            this.supplierId = partner.requireId();
        }
        this.previousName = partner.getName();
        this.previousTaxCode = partner.getTaxCode();
        this.requestedName = Objects.requireNonNull(requestedName, "requestedName");
        this.requestedTaxCode = requestedTaxCode;
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public PartnerKind getPartnerKind() {
        return customerId != null ? PartnerKind.CUSTOMER : PartnerKind.SUPPLIER;
    }

    public UUID getPartnerId() {
        return customerId != null ? customerId : Objects.requireNonNull(supplierId, "supplierId");
    }

    public String getPreviousName() {
        return previousName;
    }

    public @Nullable String getPreviousTaxCode() {
        return previousTaxCode;
    }

    public String getRequestedName() {
        return requestedName;
    }

    public @Nullable String getRequestedTaxCode() {
        return requestedTaxCode;
    }

    public String getReason() {
        return reason;
    }

    public IdentityChangeStatus getStatus() {
        return status;
    }

    public @Nullable UUID getDecidedBy() {
        return decidedBy;
    }

    public @Nullable Instant getDecidedAt() {
        return decidedAt;
    }

    public @Nullable String getDecisionNote() {
        return decisionNote;
    }

    /** Đối tác còn đúng thông tin lúc đề nghị. */
    boolean isBasedOn(Partner partner) {
        return previousName.equals(partner.getName()) && Objects.equals(previousTaxCode, partner.getTaxCode());
    }

    void approve(UUID approver, Instant at, @Nullable String note) {
        requireDecider(approver);
        decide(IdentityChangeStatus.APPROVED, approver, at, note);
    }

    void reject(UUID decider, Instant at, String note) {
        requireDecider(decider);
        decide(IdentityChangeStatus.REJECTED, decider, at, Objects.requireNonNull(note, "note"));
    }

    void cancel(UUID requester, Instant at) {
        requirePending();
        if (!requester.equals(getCreatedBy())) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN, "Chỉ người đề nghị mới hủy được đề nghị sửa thông tin");
        }
        decide(IdentityChangeStatus.CANCELLED, requester, at, null);
    }

    /** Đề nghị còn chờ và {@code decider} khác người đề nghị; gọi trước khi kiểm nội dung để báo lỗi đúng thứ tự. */
    void requireDecider(UUID decider) {
        requirePending();
        if (decider.equals(getCreatedBy())) {
            throw new BusinessException(
                    MasterDataErrorCode.SELF_APPROVAL, "Người đề nghị sửa thông tin không được tự duyệt hay từ chối");
        }
    }

    private void requirePending() {
        if (status != IdentityChangeStatus.PENDING) {
            throw new BusinessException(
                    MasterDataErrorCode.INVALID_STATE,
                    "Đề nghị sửa thông tin không còn chờ duyệt (đang là " + status + ")");
        }
    }

    private void decide(IdentityChangeStatus next, UUID by, Instant at, @Nullable String note) {
        this.status = next;
        this.decidedBy = Objects.requireNonNull(by, "by");
        this.decidedAt = Objects.requireNonNull(at, "at");
        this.decisionNote = note;
    }
}
