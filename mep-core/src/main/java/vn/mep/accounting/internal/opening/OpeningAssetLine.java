package vn.mep.accounting.internal.opening;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng thẻ TSCĐ đầu kỳ của {@link OpeningBalance}, ánh xạ {@code acc.opening_balance_asset_line}; không {@code @AuditTrail} (xem
 * {@link OpeningAccountLine}).
 */
@Entity
@Table(schema = "acc", name = "opening_balance_asset_line")
public class OpeningAssetLine extends TenantEntity implements DocumentLine {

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

    @Column(name = "asset_account", nullable = false, updatable = false, length = 20)
    private String assetAccount;

    @Column(name = "accumulated_account", nullable = false, updatable = false, length = 20)
    private String accumulatedAccount;

    @Column(name = "expense_account", nullable = false, updatable = false, length = 20)
    private String expenseAccount;

    @Column(name = "original_cost", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal originalCost;

    @Column(name = "accumulated_depreciation", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal accumulatedDepreciation;

    @Column(name = "remaining_months", nullable = false, updatable = false)
    private int remainingMonths;

    @Column(name = "in_service_date", nullable = false, updatable = false)
    private LocalDate inServiceDate;

    /** Dành cho JPA. */
    protected OpeningAssetLine() {
        this.code = "";
        this.name = "";
        this.orgUnitId = new UUID(0, 0);
        this.assetAccount = "";
        this.accumulatedAccount = "";
        this.expenseAccount = "";
        this.originalCost = BigDecimal.ZERO;
        this.accumulatedDepreciation = BigDecimal.ZERO;
        this.inServiceDate = LocalDate.EPOCH;
    }

    OpeningAssetLine(OpeningBalance openingBalance, int lineNo, OpeningBalance.Asset content) {
        this.openingBalance = Objects.requireNonNull(openingBalance, "openingBalance");
        this.lineNo = lineNo;
        this.code = content.code();
        this.name = content.name();
        this.orgUnitId = content.orgUnitId();
        this.assetAccount = content.assetAccount();
        this.accumulatedAccount = content.accumulatedAccount();
        this.expenseAccount = content.expenseAccount();
        this.originalCost = Amounts.vnd(content.originalCost());
        this.accumulatedDepreciation = Amounts.vnd(content.accumulatedDepreciation());
        this.remainingMonths = content.remainingMonths();
        this.inServiceDate = content.inServiceDate();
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

    OpeningBalance.Asset content() {
        return new OpeningBalance.Asset(
                code,
                name,
                orgUnitId,
                assetAccount,
                accumulatedAccount,
                expenseAccount,
                originalCost,
                accumulatedDepreciation,
                remainingMonths,
                inServiceDate);
    }
}
