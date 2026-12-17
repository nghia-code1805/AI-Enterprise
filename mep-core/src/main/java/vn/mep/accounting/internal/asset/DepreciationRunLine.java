package vn.mep.accounting.internal.asset;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng của {@link DepreciationRun}, ánh xạ {@code acc.depreciation_run_line}: khấu hao của một thẻ TSCĐ trong tháng, hao mòn
 * lũy kế của thẻ lúc tính (điều kiện để duyệt) và các tài khoản chép từ thẻ. Chỉ đổi qua {@link DepreciationRun#replaceLines}.
 */
@Entity
@Table(schema = "acc", name = "depreciation_run_line")
@AuditTrail
public class DepreciationRunLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng. */
    record Content(
            UUID fixedAssetId,
            BigDecimal amount,
            BigDecimal accumulatedBefore,
            String expenseAccount,
            String accumulatedAccount,
            UUID orgUnitId) {

        Content {
            Objects.requireNonNull(fixedAssetId, "fixedAssetId");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(accumulatedBefore, "accumulatedBefore");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(accumulatedAccount, "accumulatedAccount");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "depreciation_run_id", nullable = false, updatable = false)
    private DepreciationRun depreciationRun;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "fixed_asset_id", nullable = false)
    private UUID fixedAssetId;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "accumulated_before", nullable = false, precision = 19, scale = 0)
    private BigDecimal accumulatedBefore;

    @Column(name = "expense_account", nullable = false, length = 20)
    private String expenseAccount;

    @Column(name = "accumulated_account", nullable = false, length = 20)
    private String accumulatedAccount;

    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;

    /** Dành cho JPA: Hibernate gán {@code depreciationRun} từ cột {@code depreciation_run_id} khi nạp. */
    protected DepreciationRunLine() {
        this.fixedAssetId = new UUID(0, 0);
        this.amount = BigDecimal.ZERO;
        this.accumulatedBefore = BigDecimal.ZERO;
        this.expenseAccount = "";
        this.accumulatedAccount = "";
        this.orgUnitId = new UUID(0, 0);
    }

    DepreciationRunLine(DepreciationRun depreciationRun, int lineNo, Content content) {
        this.depreciationRun = Objects.requireNonNull(depreciationRun, "depreciationRun");
        this.lineNo = lineNo;
        this.fixedAssetId = content.fixedAssetId();
        this.amount = Amounts.vnd(content.amount());
        this.accumulatedBefore = Amounts.vnd(content.accumulatedBefore());
        this.expenseAccount = content.expenseAccount();
        this.accumulatedAccount = content.accumulatedAccount();
        this.orgUnitId = content.orgUnitId();
    }

    @Override
    public String documentType() {
        return DepreciationRun.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return depreciationRun.requireId();
    }

    void change(Content content) {
        this.fixedAssetId = content.fixedAssetId();
        this.amount = Amounts.vnd(content.amount());
        this.accumulatedBefore = Amounts.vnd(content.accumulatedBefore());
        this.expenseAccount = content.expenseAccount();
        this.accumulatedAccount = content.accumulatedAccount();
        this.orgUnitId = content.orgUnitId();
    }

    Content content() {
        return new Content(fixedAssetId, amount, accumulatedBefore, expenseAccount, accumulatedAccount, orgUnitId);
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getFixedAssetId() {
        return fixedAssetId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getAccumulatedBefore() {
        return accumulatedBefore;
    }

    public String getExpenseAccount() {
        return expenseAccount;
    }

    public String getAccumulatedAccount() {
        return accumulatedAccount;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("fixedAssetId", fixedAssetId);
        content.put("amount", amount);
        content.put("accumulatedBefore", accumulatedBefore);
        content.put("expenseAccount", expenseAccount);
        content.put("accumulatedAccount", accumulatedAccount);
        content.put("orgUnitId", orgUnitId);
        return content;
    }
}
