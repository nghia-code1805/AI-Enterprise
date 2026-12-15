package vn.mep.accounting.internal.openitem;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.gl.PartnerType;

/** Lần khớp công nợ, ánh xạ <b>chỉ đọc</b> {@code acc.clearing} (ADR 0034). Ghi và hủy chỉ qua {@link OpenItemBook}. */
@Entity
@Immutable
@Table(schema = "acc", name = "clearing")
public class Clearing {

    @Id
    @Column(name = "id")
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind")
    private ClearingKind kind;

    @Column(name = "account_code")
    private String accountCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_type")
    private PartnerType partnerType;

    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "amount", precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "journal_entry_id")
    private @Nullable UUID journalEntryId;

    @Column(name = "note")
    private @Nullable String note;

    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    private ClearingStatus status;

    @Column(name = "cancel_reason")
    private @Nullable String cancelReason;

    @Column(name = "cancelled_at")
    private @Nullable Instant cancelledAt;

    @Column(name = "cancelled_by")
    private @Nullable UUID cancelledBy;

    @Column(name = "version")
    private long version;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "created_by")
    private UUID createdBy;

    /** Dành cho JPA: Hibernate ghi đè các giá trị tạm này khi nạp. */
    protected Clearing() {
        UUID none = new UUID(0L, 0L);
        this.id = none;
        this.kind = ClearingKind.MANUAL;
        this.accountCode = "";
        this.partnerType = PartnerType.CUSTOMER;
        this.partnerId = none;
        this.amount = BigDecimal.ZERO;
        this.status = ClearingStatus.ACTIVE;
        this.createdAt = Instant.EPOCH;
        this.createdBy = none;
    }

    public UUID getId() {
        return id;
    }

    public ClearingKind getKind() {
        return kind;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public PartnerType getPartnerType() {
        return partnerType;
    }

    public UUID getPartnerId() {
        return partnerId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public @Nullable UUID getJournalEntryId() {
        return journalEntryId;
    }

    public @Nullable String getNote() {
        return note;
    }

    public ClearingStatus getStatus() {
        return status;
    }

    public @Nullable String getCancelReason() {
        return cancelReason;
    }

    public @Nullable Instant getCancelledAt() {
        return cancelledAt;
    }

    public @Nullable UUID getCancelledBy() {
        return cancelledBy;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }
}
