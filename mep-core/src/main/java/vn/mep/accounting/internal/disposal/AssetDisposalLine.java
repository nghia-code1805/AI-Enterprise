package vn.mep.accounting.internal.disposal;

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
 * Dòng của {@link AssetDisposal}, ánh xạ {@code acc.asset_disposal_line}: một thẻ tài sản cố định hoặc một thẻ 242, số của thẻ lúc tính (điều
 * kiện để duyệt) và các tài khoản chép từ thẻ. Chỉ đổi qua {@link AssetDisposal#replaceLines}.
 */
@Entity
@Table(schema = "acc", name = "asset_disposal_line")
@AuditTrail
public class AssetDisposalLine extends TenantEntity implements DocumentLine {

    /**
     * Nội dung một dòng; đúng một trong {@code fixedAssetId}, {@code deferredExpenseId} có giá trị.
     *
     * @param accumulatedBefore hao mòn, hoặc số đã phân bổ của thẻ lúc tính
     * @param depreciation khấu hao còn thiếu tới hết tháng ghi giảm; thẻ 242 luôn 0
     * @param writtenOff phần còn lại ra khỏi sổ
     */
    record Content(
            @Nullable UUID fixedAssetId,
            @Nullable UUID deferredExpenseId,
            BigDecimal initialAmount,
            BigDecimal accumulatedBefore,
            BigDecimal depreciation,
            BigDecimal writtenOff,
            String writeOffAccount,
            String cardAccount,
            @Nullable String accumulatedAccount,
            String expenseAccount,
            UUID orgUnitId) {

        Content {
            if ((fixedAssetId == null) == (deferredExpenseId == null)) {
                throw new IllegalArgumentException("Dòng ghi giảm có đúng một thẻ.");
            }
            initialAmount = Amounts.vnd(initialAmount);
            accumulatedBefore = Amounts.vnd(accumulatedBefore);
            depreciation = Amounts.vnd(depreciation);
            writtenOff = Amounts.vnd(writtenOff);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "asset_disposal_id", nullable = false, updatable = false)
    private AssetDisposal assetDisposal;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "fixed_asset_id")
    private @Nullable UUID fixedAssetId;

    @Column(name = "deferred_expense_id")
    private @Nullable UUID deferredExpenseId;

    @Column(name = "initial_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal initialAmount;

    @Column(name = "accumulated_before", nullable = false, precision = 19, scale = 0)
    private BigDecimal accumulatedBefore;

    @Column(name = "depreciation_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal depreciationAmount;

    @Column(name = "written_off_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal writtenOffAmount;

    @Column(name = "write_off_account", nullable = false, length = 20)
    private String writeOffAccount;

    @Column(name = "card_account", nullable = false, length = 20)
    private String cardAccount;

    @Column(name = "accumulated_account", length = 20)
    private @Nullable String accumulatedAccount;

    @Column(name = "expense_account", nullable = false, length = 20)
    private String expenseAccount;

    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;

    /** Dành cho JPA: Hibernate gán {@code assetDisposal} từ cột {@code asset_disposal_id} khi nạp. */
    protected AssetDisposalLine() {
        this.initialAmount = BigDecimal.ZERO;
        this.accumulatedBefore = BigDecimal.ZERO;
        this.depreciationAmount = BigDecimal.ZERO;
        this.writtenOffAmount = BigDecimal.ZERO;
        this.writeOffAccount = "";
        this.cardAccount = "";
        this.expenseAccount = "";
        this.orgUnitId = new UUID(0, 0);
    }

    AssetDisposalLine(AssetDisposal assetDisposal, int lineNo, Content content) {
        this.assetDisposal = Objects.requireNonNull(assetDisposal, "assetDisposal");
        this.lineNo = lineNo;
        this.fixedAssetId = content.fixedAssetId();
        this.deferredExpenseId = content.deferredExpenseId();
        this.initialAmount = content.initialAmount();
        this.accumulatedBefore = content.accumulatedBefore();
        this.depreciationAmount = content.depreciation();
        this.writtenOffAmount = content.writtenOff();
        this.writeOffAccount = content.writeOffAccount();
        this.cardAccount = content.cardAccount();
        this.accumulatedAccount = content.accumulatedAccount();
        this.expenseAccount = content.expenseAccount();
        this.orgUnitId = content.orgUnitId();
    }

    @Override
    public String documentType() {
        return AssetDisposal.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return assetDisposal.requireId();
    }

    void change(Content content) {
        this.fixedAssetId = content.fixedAssetId();
        this.deferredExpenseId = content.deferredExpenseId();
        this.initialAmount = content.initialAmount();
        this.accumulatedBefore = content.accumulatedBefore();
        this.depreciationAmount = content.depreciation();
        this.writtenOffAmount = content.writtenOff();
        this.writeOffAccount = content.writeOffAccount();
        this.cardAccount = content.cardAccount();
        this.accumulatedAccount = content.accumulatedAccount();
        this.expenseAccount = content.expenseAccount();
        this.orgUnitId = content.orgUnitId();
    }

    Content content() {
        return new Content(
                fixedAssetId,
                deferredExpenseId,
                initialAmount,
                accumulatedBefore,
                depreciationAmount,
                writtenOffAmount,
                writeOffAccount,
                cardAccount,
                accumulatedAccount,
                expenseAccount,
                orgUnitId);
    }

    public int getLineNo() {
        return lineNo;
    }

    public @Nullable UUID getFixedAssetId() {
        return fixedAssetId;
    }

    public @Nullable UUID getDeferredExpenseId() {
        return deferredExpenseId;
    }

    public BigDecimal getInitialAmount() {
        return initialAmount;
    }

    public BigDecimal getAccumulatedBefore() {
        return accumulatedBefore;
    }

    public BigDecimal getDepreciationAmount() {
        return depreciationAmount;
    }

    public BigDecimal getWrittenOffAmount() {
        return writtenOffAmount;
    }

    public String getWriteOffAccount() {
        return writeOffAccount;
    }

    public String getCardAccount() {
        return cardAccount;
    }

    public @Nullable String getAccumulatedAccount() {
        return accumulatedAccount;
    }

    public String getExpenseAccount() {
        return expenseAccount;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("fixedAssetId", fixedAssetId);
        content.put("deferredExpenseId", deferredExpenseId);
        content.put("initialAmount", initialAmount);
        content.put("accumulatedBefore", accumulatedBefore);
        content.put("depreciationAmount", depreciationAmount);
        content.put("writtenOffAmount", writtenOffAmount);
        content.put("writeOffAccount", writeOffAccount);
        content.put("cardAccount", cardAccount);
        content.put("accumulatedAccount", accumulatedAccount);
        content.put("expenseAccount", expenseAccount);
        content.put("orgUnitId", orgUnitId);
        return content;
    }
}
