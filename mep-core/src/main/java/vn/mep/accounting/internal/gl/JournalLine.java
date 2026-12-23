package vn.mep.accounting.internal.gl;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * Dòng bút toán trong sổ cái, ánh xạ <b>chỉ đọc</b> {@code acc.journal_line} (ADR 0032); trỏ về đầu bằng id, không quan hệ JPA.
 * Ghi bằng {@link GeneralLedger#post}.
 */
@Entity
@Immutable
@Table(schema = "acc", name = "journal_line")
public class JournalLine {

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "journal_entry_id")
    private UUID journalEntryId;

    @Column(name = "line_no")
    private int lineNo;

    @Column(name = "account_code")
    private String accountCode;

    @Column(name = "system_code")
    private String systemCode;

    @Column(name = "debit", precision = 19, scale = 0)
    private BigDecimal debit;

    @Column(name = "credit", precision = 19, scale = 0)
    private BigDecimal credit;

    @Column(name = "description")
    private @Nullable String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_type")
    private @Nullable PartnerType partnerType;

    @Column(name = "partner_id")
    private @Nullable UUID partnerId;

    @Column(name = "org_unit_id")
    private @Nullable UUID orgUnitId;

    @Column(name = "currency", length = 3)
    private @Nullable String currency;

    @Column(name = "fx_amount", precision = 19, scale = 3)
    private @Nullable BigDecimal fxAmount;

    @Column(name = "fx_rate", precision = 19, scale = 4)
    private @Nullable BigDecimal fxRate;

    @Column(name = "production_order_id")
    private @Nullable UUID productionOrderId;

    /** Dành cho JPA: Hibernate ghi đè các giá trị tạm này khi nạp. */
    protected JournalLine() {
        UUID none = new UUID(0L, 0L);
        this.id = none;
        this.journalEntryId = none;
        this.accountCode = "";
        this.systemCode = "";
        this.debit = BigDecimal.ZERO;
        this.credit = BigDecimal.ZERO;
    }

    public UUID getId() {
        return id;
    }

    public UUID getJournalEntryId() {
        return journalEntryId;
    }

    public int getLineNo() {
        return lineNo;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public String getSystemCode() {
        return systemCode;
    }

    public BigDecimal getDebit() {
        return debit;
    }

    public BigDecimal getCredit() {
        return credit;
    }

    public @Nullable String getDescription() {
        return description;
    }

    public @Nullable PartnerType getPartnerType() {
        return partnerType;
    }

    public @Nullable UUID getPartnerId() {
        return partnerId;
    }

    public @Nullable UUID getOrgUnitId() {
        return orgUnitId;
    }

    /** Ngoại tệ gốc của dòng (ADR 0041), trống nếu dòng chỉ có VND. */
    public @Nullable String getCurrency() {
        return currency;
    }

    public @Nullable BigDecimal getFxAmount() {
        return fxAmount;
    }

    public @Nullable BigDecimal getFxRate() {
        return fxRate;
    }

    /** Lệnh sản xuất chịu chi phí, chỉ dòng 154, 621, 622, 627. */
    public @Nullable UUID getProductionOrderId() {
        return productionOrderId;
    }
}
