package vn.mep.accounting.internal.opening;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng thẻ chi phí chờ phân bổ đầu kỳ của {@link OpeningBalance}, ánh xạ {@code acc.opening_balance_deferred_line}; không
 * {@code @AuditTrail} (xem {@link OpeningAccountLine}).
 */
@Entity
@Table(schema = "acc", name = "opening_balance_deferred_line")
public class OpeningDeferredLine extends TenantEntity implements DocumentLine {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "opening_balance_id", nullable = false, updatable = false)
    private OpeningBalance openingBalance;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, updatable = false, length = 200)
    private String name;

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private UUID orgUnitId;

    @Column(name = "deferred_account", nullable = false, updatable = false, length = 20)
    private String deferredAccount;

    @Column(name = "expense_account", nullable = false, updatable = false, length = 20)
    private String expenseAccount;

    @Column(name = "remaining_amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal remainingAmount;

    @Column(name = "remaining_periods", nullable = false, updatable = false)
    private int remainingPeriods;

    /** Dành cho JPA. */
    protected OpeningDeferredLine() {
        this.code = "";
        this.name = "";
        this.orgUnitId = new UUID(0, 0);
        this.deferredAccount = "";
        this.expenseAccount = "";
        this.remainingAmount = BigDecimal.ZERO;
    }

    OpeningDeferredLine(OpeningBalance openingBalance, int lineNo, OpeningBalance.DeferredItem content) {
        this.openingBalance = Objects.requireNonNull(openingBalance, "openingBalance");
        this.lineNo = lineNo;
        this.code = content.code();
        this.name = content.name();
        this.orgUnitId = content.orgUnitId();
        this.deferredAccount = content.deferredAccount();
        this.expenseAccount = content.expenseAccount();
        this.remainingAmount = Amounts.vnd(content.remainingAmount());
        this.remainingPeriods = content.remainingPeriods();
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

    OpeningBalance.DeferredItem content() {
        return new OpeningBalance.DeferredItem(
                code, name, orgUnitId, deferredAccount, expenseAccount, remainingAmount, remainingPeriods);
    }
}
