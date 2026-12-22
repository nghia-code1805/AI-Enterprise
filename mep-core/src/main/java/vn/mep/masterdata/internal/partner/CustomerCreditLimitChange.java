package vn.mep.masterdata.internal.partner;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Đề nghị tăng hạn mức công nợ của khách hàng (ADR 0050). Không phải chứng từ: không số chứng từ, không bút toán. Người đề nghị là
 * {@code createdBy}; người khác người đề nghị duyệt hoặc từ chối, người đề nghị tự hủy. Hạn mức của khách hàng chỉ đổi khi duyệt,
 * do service làm cùng transaction.
 */
@Entity
@Table(schema = "md", name = "customer_credit_limit_change")
@AuditTrail
public class CustomerCreditLimitChange extends TenantEntity {

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "previous_limit", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal previousLimit;

    @Column(name = "requested_limit", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal requestedLimit;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private CreditLimitChangeStatus status;

    @Column(name = "decided_by")
    private @Nullable UUID decidedBy;

    @Column(name = "decided_at")
    private @Nullable Instant decidedAt;

    @Column(name = "decision_note", length = 500)
    private @Nullable String decisionNote;

    /** Dành cho JPA. */
    protected CustomerCreditLimitChange() {
        this.customerId = new UUID(0, 0);
        this.previousLimit = BigDecimal.ZERO;
        this.requestedLimit = BigDecimal.ZERO;
        this.reason = "";
        this.status = CreditLimitChangeStatus.PENDING;
    }

    public CustomerCreditLimitChange(
            UUID customerId, BigDecimal previousLimit, BigDecimal requestedLimit, String reason) {
        this.customerId = Objects.requireNonNull(customerId, "customerId");
        this.previousLimit = Amounts.vnd(Objects.requireNonNull(previousLimit, "previousLimit"));
        this.requestedLimit = Amounts.vnd(Objects.requireNonNull(requestedLimit, "requestedLimit"));
        if (this.requestedLimit.compareTo(this.previousLimit) <= 0) {
            throw new IllegalArgumentException("Đề nghị chỉ dành cho việc tăng hạn mức.");
        }
        this.reason = Objects.requireNonNull(reason, "reason");
        this.status = CreditLimitChangeStatus.PENDING;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public BigDecimal getPreviousLimit() {
        return previousLimit;
    }

    public BigDecimal getRequestedLimit() {
        return requestedLimit;
    }

    public String getReason() {
        return reason;
    }

    public CreditLimitChangeStatus getStatus() {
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

    /** Duyệt: người duyệt khác người đề nghị (mục 10.3, ADR 0050), không có ngoại lệ của Giám đốc. */
    public void approve(UUID approver, Instant at, @Nullable String note) {
        requireDecider(approver);
        decide(CreditLimitChangeStatus.APPROVED, approver, at, note);
    }

    /** Từ chối kèm lý do: người từ chối khác người đề nghị (người đề nghị dùng {@link #cancel}). */
    public void reject(UUID decider, Instant at, String note) {
        requireDecider(decider);
        decide(CreditLimitChangeStatus.REJECTED, decider, at, Objects.requireNonNull(note, "note"));
    }

    /** Người đề nghị tự hủy đề nghị đang chờ. */
    public void cancel(UUID requester, Instant at) {
        requirePending();
        if (!requester.equals(getCreatedBy())) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN, "Chỉ người đề nghị mới hủy được đề nghị tăng hạn mức");
        }
        decide(CreditLimitChangeStatus.CANCELLED, requester, at, null);
    }

    /** Đề nghị còn chờ và {@code decider} khác người đề nghị; gọi trước khi kiểm hạn mức để báo lỗi đúng thứ tự. */
    public void requireDecider(UUID decider) {
        requirePending();
        if (decider.equals(getCreatedBy())) {
            throw new BusinessException(
                    MasterDataErrorCode.SELF_APPROVAL, "Người đề nghị tăng hạn mức không được tự duyệt hay từ chối");
        }
    }

    private void requirePending() {
        if (status != CreditLimitChangeStatus.PENDING) {
            throw new BusinessException(
                    MasterDataErrorCode.INVALID_STATE,
                    "Đề nghị tăng hạn mức không còn chờ duyệt (đang là " + status + ")");
        }
    }

    private void decide(CreditLimitChangeStatus next, UUID by, Instant at, @Nullable String note) {
        this.status = next;
        this.decidedBy = Objects.requireNonNull(by, "by");
        this.decidedAt = Objects.requireNonNull(at, "at");
        this.decisionNote = note;
    }
}
