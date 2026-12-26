package vn.mep.accounting.internal.posting;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Một sự kiện trong hàng đợi của bộ hạch toán, ánh xạ {@code acc.posting_event} (ADR 0033): {@code POSTED} (có bút toán),
 * {@code ERROR} (chờ kế toán hạch toán lại hoặc bỏ qua) hoặc {@code IGNORED}. Giữ bản chép nội dung sự kiện để hạch toán lại sau
 * khi outbox đã dọn sự kiện. Không gắn {@code @AuditTrail}: nội dung là cột lớn; người bỏ qua và lý do nằm ở chính dòng.
 */
@Entity
@Table(schema = "acc", name = "posting_event")
public class PostingEvent extends TenantEntity {

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "event_type", nullable = false, updatable = false, length = 100)
    private String eventType;

    @Column(name = "event_code", nullable = false, updatable = false, length = 20)
    private String eventCode;

    @Column(name = "document_type", length = 30)
    private @Nullable String documentType;

    @Column(name = "document_id")
    private @Nullable UUID documentId;

    @Column(name = "doc_no", length = 30)
    private @Nullable String docNo;

    @Column(name = "doc_date")
    private @Nullable LocalDate docDate;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, updatable = false)
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private PostingEventStatus status;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "error_code", length = 60)
    private @Nullable String errorCode;

    @Column(name = "error_detail")
    private @Nullable String errorDetail;

    @Column(name = "journal_entry_id")
    private @Nullable UUID journalEntryId;

    @Column(name = "posting_rule_id")
    private @Nullable UUID postingRuleId;

    @Column(name = "ignore_reason", length = 500)
    private @Nullable String ignoreReason;

    /** Dành cho JPA. */
    protected PostingEvent() {
        this.eventId = new UUID(0L, 0L);
        this.eventType = "";
        this.eventCode = "";
        this.payload = "{}";
        this.status = PostingEventStatus.ERROR;
    }

    /** Sự kiện vừa nhận, chưa có kết quả: người gọi đặt {@link #posted} hoặc {@link #failed} trước khi lưu. */
    PostingEvent(UUID eventId, String eventType, String eventCode, String payload) {
        this.eventId = Objects.requireNonNull(eventId, "eventId");
        this.eventType = Objects.requireNonNull(eventType, "eventType");
        this.eventCode = Objects.requireNonNull(eventCode, "eventCode");
        this.payload = Objects.requireNonNull(payload, "payload");
        this.status = PostingEventStatus.ERROR;
        this.attempts = 1;
    }

    /** Ghi các trường chung đã đọc được từ nội dung (chứng từ nguồn, ngày). */
    void describe(PostingEnvelope envelope) {
        this.documentType = envelope.documentType();
        this.documentId = envelope.documentId();
        this.docNo = envelope.docNo();
        this.docDate = envelope.docDate();
    }

    /** @param ruleId quy tắc đã dùng; trống với sự kiện đảo (ADR 0067) */
    void posted(UUID entryId, @Nullable UUID ruleId) {
        this.status = PostingEventStatus.POSTED;
        this.journalEntryId = Objects.requireNonNull(entryId, "entryId");
        this.postingRuleId = ruleId;
        this.errorCode = null;
        this.errorDetail = null;
    }

    void failed(String code, String detail, @Nullable UUID ruleId) {
        this.status = PostingEventStatus.ERROR;
        this.errorCode = Objects.requireNonNull(code, "code");
        this.errorDetail = Objects.requireNonNull(detail, "detail");
        this.postingRuleId = ruleId;
    }

    /** Bắt đầu một lần hạch toán lại (chỉ từ {@code ERROR}). */
    void retrying() {
        requireError();
        this.attempts++;
    }

    void ignore(String reason) {
        requireError();
        this.status = PostingEventStatus.IGNORED;
        this.ignoreReason = Objects.requireNonNull(reason, "reason");
    }

    private void requireError() {
        if (status != PostingEventStatus.ERROR) {
            throw new BusinessException(
                    AccountingErrorCode.POSTING_EVENT_INVALID_STATE,
                    "Sự kiện hạch toán đang ở " + status + ", chỉ sự kiện lỗi mới hạch toán lại hoặc bỏ qua được.");
        }
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getEventCode() {
        return eventCode;
    }

    public @Nullable String getDocumentType() {
        return documentType;
    }

    public @Nullable UUID getDocumentId() {
        return documentId;
    }

    public @Nullable String getDocNo() {
        return docNo;
    }

    public @Nullable LocalDate getDocDate() {
        return docDate;
    }

    public String getPayload() {
        return payload;
    }

    public PostingEventStatus getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public @Nullable String getErrorCode() {
        return errorCode;
    }

    public @Nullable String getErrorDetail() {
        return errorDetail;
    }

    public @Nullable UUID getJournalEntryId() {
        return journalEntryId;
    }

    public @Nullable UUID getPostingRuleId() {
        return postingRuleId;
    }

    public @Nullable String getIgnoreReason() {
        return ignoreReason;
    }
}
