package vn.mep.accounting.internal.openitem;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.gl.PartnerType;

/**
 * Khoản công nợ mở, ánh xạ <b>chỉ đọc</b> {@code acc.open_item} (ADR 0034). Ghi và đổi số còn mở chỉ qua {@link OpenItemBook}.
 */
@Entity
@Immutable
@Table(schema = "acc", name = "open_item")
public class OpenItem {

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "journal_entry_id")
    private UUID journalEntryId;

    @Column(name = "journal_line_id")
    private UUID journalLineId;

    @Column(name = "account_code")
    private String accountCode;

    @Column(name = "system_code")
    private String systemCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_type")
    private PartnerType partnerType;

    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "org_unit_id")
    private UUID orgUnitId;

    @Enumerated(EnumType.STRING)
    @Column(name = "side")
    private ItemSide side;

    @Column(name = "amount", precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "open_amount", precision = 19, scale = 0)
    private BigDecimal openAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    private OpenItemStatus status;

    @Column(name = "doc_date")
    private LocalDate docDate;

    @Column(name = "due_date")
    private @Nullable LocalDate dueDate;

    @Column(name = "source_doc_type")
    private String sourceDocType;

    @Column(name = "source_doc_id")
    private UUID sourceDocId;

    @Column(name = "source_doc_no")
    private @Nullable String sourceDocNo;

    @Column(name = "settles_doc_type")
    private @Nullable String settlesDocType;

    @Column(name = "settles_doc_id")
    private @Nullable UUID settlesDocId;

    @Column(name = "version")
    private long version;

    @Column(name = "created_at")
    private Instant createdAt;

    /** Dành cho JPA: Hibernate ghi đè các giá trị tạm này khi nạp. */
    protected OpenItem() {
        UUID none = new UUID(0L, 0L);
        this.id = none;
        this.journalEntryId = none;
        this.journalLineId = none;
        this.accountCode = "";
        this.systemCode = "";
        this.partnerType = PartnerType.CUSTOMER;
        this.partnerId = none;
        this.orgUnitId = none;
        this.side = ItemSide.DEBIT;
        this.amount = BigDecimal.ZERO;
        this.openAmount = BigDecimal.ZERO;
        this.status = OpenItemStatus.OPEN;
        this.docDate = LocalDate.EPOCH;
        this.sourceDocType = "";
        this.sourceDocId = none;
        this.createdAt = Instant.EPOCH;
    }

    public UUID getId() {
        return id;
    }

    public UUID getJournalEntryId() {
        return journalEntryId;
    }

    public UUID getJournalLineId() {
        return journalLineId;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public String getSystemCode() {
        return systemCode;
    }

    public PartnerType getPartnerType() {
        return partnerType;
    }

    public UUID getPartnerId() {
        return partnerId;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public ItemSide getSide() {
        return side;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getOpenAmount() {
        return openAmount;
    }

    public OpenItemStatus getStatus() {
        return status;
    }

    public LocalDate getDocDate() {
        return docDate;
    }

    public @Nullable LocalDate getDueDate() {
        return dueDate;
    }

    public String getSourceDocType() {
        return sourceDocType;
    }

    public UUID getSourceDocId() {
        return sourceDocId;
    }

    public @Nullable String getSourceDocNo() {
        return sourceDocNo;
    }

    public @Nullable String getSettlesDocType() {
        return settlesDocType;
    }

    public @Nullable UUID getSettlesDocId() {
        return settlesDocId;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
