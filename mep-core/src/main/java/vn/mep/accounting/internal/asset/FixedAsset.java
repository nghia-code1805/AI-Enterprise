package vn.mep.accounting.internal.asset;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Thẻ tài sản cố định, ánh xạ {@code acc.fixed_asset} (ADR 0038). Mã, nguyên giá, số tháng, ngày đưa vào sử dụng, tài khoản nguyên
 * giá và hao mòn không đổi sau khi tạo (bút toán tham chiếu chúng). Tên, bộ phận sử dụng và tài khoản chi phí đổi được ({@link
 * #reassign}, chỉ ảnh hưởng các lần khấu hao sau); hao mòn lũy kế đổi qua {@link #addDepreciation} / {@link #removeDepreciation} khi
 * chứng từ khấu hao ghi sổ hoặc bị đảo.
 */
@Entity
@Table(schema = "acc", name = "fixed_asset")
@AuditTrail
public class FixedAsset extends TenantEntity {

    /** Nội dung thẻ khi tạo. */
    record Content(
            String code,
            String name,
            UUID orgUnitId,
            String assetAccount,
            String accumulatedAccount,
            String expenseAccount,
            BigDecimal originalCost,
            BigDecimal accumulatedDepreciation,
            int usefulLifeMonths,
            LocalDate inServiceDate,
            @Nullable UUID acquisitionId) {

        Content {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(assetAccount, "assetAccount");
            Objects.requireNonNull(accumulatedAccount, "accumulatedAccount");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(originalCost, "originalCost");
            Objects.requireNonNull(accumulatedDepreciation, "accumulatedDepreciation");
            Objects.requireNonNull(inServiceDate, "inServiceDate");
        }
    }

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;

    @Column(name = "asset_account", nullable = false, updatable = false, length = 20)
    private String assetAccount;

    @Column(name = "accumulated_account", nullable = false, updatable = false, length = 20)
    private String accumulatedAccount;

    @Column(name = "expense_account", nullable = false, length = 20)
    private String expenseAccount;

    @Column(name = "original_cost", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal originalCost;

    @Column(name = "accumulated_depreciation", nullable = false, precision = 19, scale = 0)
    private BigDecimal accumulatedDepreciation;

    @Column(name = "useful_life_months", nullable = false, updatable = false)
    private int usefulLifeMonths;

    @Column(name = "in_service_date", nullable = false, updatable = false)
    private LocalDate inServiceDate;

    @Column(name = "depreciation_start", nullable = false, updatable = false)
    private LocalDate depreciationStart;

    @Column(name = "acquisition_id", updatable = false)
    private @Nullable UUID acquisitionId;

    /** Dành cho JPA. */
    protected FixedAsset() {
        this.code = "";
        this.name = "";
        this.orgUnitId = new UUID(0, 0);
        this.assetAccount = "";
        this.accumulatedAccount = "";
        this.expenseAccount = "";
        this.originalCost = BigDecimal.ZERO;
        this.accumulatedDepreciation = BigDecimal.ZERO;
        this.inServiceDate = LocalDate.EPOCH;
        this.depreciationStart = LocalDate.EPOCH;
    }

    FixedAsset(Content content) {
        this.code = content.code();
        this.name = content.name();
        this.orgUnitId = content.orgUnitId();
        this.assetAccount = content.assetAccount();
        this.accumulatedAccount = content.accumulatedAccount();
        this.expenseAccount = content.expenseAccount();
        this.originalCost = Amounts.vnd(content.originalCost());
        this.accumulatedDepreciation = Amounts.vnd(content.accumulatedDepreciation());
        this.usefulLifeMonths = content.usefulLifeMonths();
        this.inServiceDate = content.inServiceDate();
        this.depreciationStart = DepreciationSchedule.startOf(content.inServiceDate());
        this.acquisitionId = content.acquisitionId();
    }

    /** Đổi tên, bộ phận sử dụng và tài khoản chi phí khấu hao; chỉ ảnh hưởng các chứng từ khấu hao lập sau. */
    void reassign(String newName, UUID newOrgUnitId, String newExpenseAccount) {
        this.name = Objects.requireNonNull(newName, "name");
        this.orgUnitId = Objects.requireNonNull(newOrgUnitId, "orgUnitId");
        this.expenseAccount = Objects.requireNonNull(newExpenseAccount, "expenseAccount");
    }

    /** Cộng khấu hao đã ghi sổ; không vượt nguyên giá. */
    void addDepreciation(BigDecimal amount) {
        BigDecimal updated = accumulatedDepreciation.add(amount);
        if (updated.compareTo(originalCost) > 0) {
            throw new IllegalStateException("Hao mòn lũy kế của thẻ " + code + " vượt nguyên giá.");
        }
        this.accumulatedDepreciation = updated;
    }

    /** Trừ khấu hao khi đảo chứng từ khấu hao; không xuống dưới 0. */
    void removeDepreciation(BigDecimal amount) {
        BigDecimal updated = accumulatedDepreciation.subtract(amount);
        if (updated.signum() < 0) {
            throw new IllegalStateException("Hao mòn lũy kế của thẻ " + code + " âm sau khi đảo.");
        }
        this.accumulatedDepreciation = updated;
    }

    /** Khấu hao của tháng {@code period} theo lịch, trừ phần đã ghi sổ. */
    BigDecimal depreciationFor(YearMonth period) {
        return DepreciationSchedule.amountFor(
                originalCost, accumulatedDepreciation, usefulLifeMonths, depreciationStart, period);
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public String getAssetAccount() {
        return assetAccount;
    }

    public String getAccumulatedAccount() {
        return accumulatedAccount;
    }

    public String getExpenseAccount() {
        return expenseAccount;
    }

    public BigDecimal getOriginalCost() {
        return originalCost;
    }

    public BigDecimal getAccumulatedDepreciation() {
        return accumulatedDepreciation;
    }

    /** Giá trị còn lại: nguyên giá trừ hao mòn lũy kế. */
    public BigDecimal getNetBookValue() {
        return originalCost.subtract(accumulatedDepreciation);
    }

    public int getUsefulLifeMonths() {
        return usefulLifeMonths;
    }

    public LocalDate getInServiceDate() {
        return inServiceDate;
    }

    public LocalDate getDepreciationStart() {
        return depreciationStart;
    }

    public @Nullable UUID getAcquisitionId() {
        return acquisitionId;
    }
}
