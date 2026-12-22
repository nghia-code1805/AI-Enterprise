package vn.mep.accounting.internal.opening;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng công nợ theo hóa đơn còn mở của {@link OpeningBalance}, ánh xạ {@code acc.opening_balance_open_item_line}; không
 * {@code @AuditTrail} (xem {@link OpeningAccountLine}).
 */
@Entity
@Table(schema = "acc", name = "opening_balance_open_item_line")
public class OpeningOpenItemLine extends TenantEntity implements DocumentLine {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "opening_balance_id", nullable = false, updatable = false)
    private OpeningBalance openingBalance;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "account_code", nullable = false, updatable = false, length = 20)
    private String accountCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_type", nullable = false, updatable = false)
    private PartnerType partnerType;

    @Column(name = "partner_id", nullable = false, updatable = false)
    private UUID partnerId;

    @Column(name = "invoice_no", nullable = false, updatable = false, length = 50)
    private String invoiceNo;

    @Column(name = "invoice_date", nullable = false, updatable = false)
    private LocalDate invoiceDate;

    @Column(name = "due_date", updatable = false)
    private @Nullable LocalDate dueDate;

    @Column(name = "debit", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal debit;

    @Column(name = "credit", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal credit;

    @Column(name = "description", updatable = false)
    private @Nullable String description;

    /** Dành cho JPA. */
    protected OpeningOpenItemLine() {
        this.accountCode = "";
        this.partnerType = PartnerType.CUSTOMER;
        this.partnerId = new UUID(0, 0);
        this.invoiceNo = "";
        this.invoiceDate = LocalDate.EPOCH;
        this.debit = BigDecimal.ZERO;
        this.credit = BigDecimal.ZERO;
    }

    OpeningOpenItemLine(OpeningBalance openingBalance, int lineNo, OpeningBalance.OpenItem content) {
        this.openingBalance = Objects.requireNonNull(openingBalance, "openingBalance");
        this.lineNo = lineNo;
        this.accountCode = content.accountCode();
        this.partnerType = content.partnerType();
        this.partnerId = content.partnerId();
        this.invoiceNo = content.invoiceNo();
        this.invoiceDate = content.invoiceDate();
        this.dueDate = content.dueDate();
        this.debit = Amounts.vnd(content.debit());
        this.credit = Amounts.vnd(content.credit());
        this.description = content.description();
    }

    @Override
    public String documentType() {
        return OpeningBalance.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return openingBalance.requireId();
    }

    public int getLineNo() {
        return lineNo;
    }

    OpeningBalance.OpenItem content() {
        return new OpeningBalance.OpenItem(
                accountCode, partnerType, partnerId, invoiceNo, invoiceDate, dueDate, debit, credit, description);
    }
}
