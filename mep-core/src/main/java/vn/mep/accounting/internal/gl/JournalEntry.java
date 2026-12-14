package vn.mep.accounting.internal.gl;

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

/**
 * Đầu bút toán trong sổ cái, ánh xạ <b>chỉ đọc</b> {@code acc.journal_entry} (ADR 0032). Ghi bằng {@link GeneralLedger#post} (JDBC);
 * bảng chỉ thêm nên không có {@code version} hay {@code updated_*} và không kế thừa {@code TenantEntity}. RLS vẫn lọc theo tenant
 * của transaction.
 */
@Entity
@Immutable
@Table(schema = "acc", name = "journal_entry")
public class JournalEntry {

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "org_unit_id")
    private UUID orgUnitId;

    @Column(name = "entry_date")
    private LocalDate entryDate;

    @Column(name = "fiscal_period_id")
    private UUID fiscalPeriodId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type")
    private LedgerSource sourceType;

    @Column(name = "source_doc_type")
    private String sourceDocType;

    @Column(name = "source_doc_id")
    private UUID sourceDocId;

    @Column(name = "source_doc_no")
    private @Nullable String sourceDocNo;

    @Column(name = "source_event_id")
    private @Nullable UUID sourceEventId;

    @Column(name = "reversal_of_id")
    private @Nullable UUID reversalOfId;

    @Column(name = "description")
    private String description;

    @Column(name = "total_amount", precision = 19, scale = 0)
    private BigDecimal totalAmount;

    @Column(name = "retention_until")
    private LocalDate retentionUntil;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "created_by")
    private UUID createdBy;

    /** Dành cho JPA: Hibernate ghi đè các giá trị tạm này khi nạp. */
    protected JournalEntry() {
        UUID none = new UUID(0L, 0L);
        this.id = none;
        this.tenantId = none;
        this.orgUnitId = none;
        this.entryDate = LocalDate.EPOCH;
        this.fiscalPeriodId = none;
        this.sourceType = LedgerSource.MANUAL;
        this.sourceDocType = "";
        this.sourceDocId = none;
        this.description = "";
        this.totalAmount = BigDecimal.ZERO;
        this.retentionUntil = LocalDate.EPOCH;
        this.createdAt = Instant.EPOCH;
        this.createdBy = none;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public LocalDate getEntryDate() {
        return entryDate;
    }

    public UUID getFiscalPeriodId() {
        return fiscalPeriodId;
    }

    public LedgerSource getSourceType() {
        return sourceType;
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

    public @Nullable UUID getSourceEventId() {
        return sourceEventId;
    }

    public @Nullable UUID getReversalOfId() {
        return reversalOfId;
    }

    public String getDescription() {
        return description;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public LocalDate getRetentionUntil() {
        return retentionUntil;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }
}
