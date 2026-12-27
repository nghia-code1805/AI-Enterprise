package vn.mep.accounting.internal.asset;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

    /** Chứng từ của module khác sinh ra thẻ (hóa đơn mua tài sản, FA-ACQ). */
    record Source(String docType, UUID docId) {}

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
            @Nullable UUID acquisitionId,
            @Nullable Source source) {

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

    /**
     * Hao mòn lũy kế lúc nhập số dư đầu kỳ (ADR 0045), 0 với thẻ của chứng từ ghi tăng. Lịch khấu hao chia đều phần còn lại
     * (nguyên giá trừ số này) cho {@link #usefulLifeMonths} tháng kể từ {@link #depreciationStart}.
     */
    @Column(name = "opening_accumulated", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal openingAccumulated;

    /** Số tháng khấu hao kể từ {@link #depreciationStart}: thời gian sử dụng, hoặc số tháng còn lại với thẻ đầu kỳ. */
    @Column(name = "useful_life_months", nullable = false, updatable = false)
    private int usefulLifeMonths;

    @Column(name = "in_service_date", nullable = false, updatable = false)
    private LocalDate inServiceDate;

    @Column(name = "depreciation_start", nullable = false, updatable = false)
    private LocalDate depreciationStart;

    @Column(name = "acquisition_id", updatable = false)
    private @Nullable UUID acquisitionId;

    @Column(name = "source_doc_type", updatable = false, length = 30)
    private @Nullable String sourceDocType;

    @Column(name = "source_doc_id", updatable = false)
    private @Nullable UUID sourceDocId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private FixedAssetStatus status = FixedAssetStatus.ACTIVE;

    @Column(name = "cancelled_on")
    private @Nullable LocalDate cancelledOn;

    /** Phiếu đảo đã hủy thẻ. */
    @Column(name = "cancel_doc_id")
    private @Nullable UUID cancelDocId;

    @Column(name = "disposed_on")
    private @Nullable LocalDate disposedOn;

    /** Chứng từ ghi giảm đang có hiệu lực. */
    @Column(name = "disposal_id")
    private @Nullable UUID disposalId;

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
        this.openingAccumulated = BigDecimal.ZERO;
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
        this.openingAccumulated = BigDecimal.ZERO;
        this.usefulLifeMonths = content.usefulLifeMonths();
        this.inServiceDate = content.inServiceDate();
        this.depreciationStart = DepreciationSchedule.startOf(content.inServiceDate());
        this.acquisitionId = content.acquisitionId();
        Source source = content.source();
        this.sourceDocType = source == null ? null : source.docType();
        this.sourceDocId = source == null ? null : source.docId();
    }

    /**
     * Thẻ nhập số dư đầu kỳ (ADR 0045): hao mòn lũy kế của hệ thống cũ là mốc, {@code usefulLifeMonths} của {@code content} là số
     * tháng khấu hao còn lại, khấu hao bắt đầu từ tháng chuyển đổi.
     */
    static FixedAsset opening(Content content, LocalDate conversionDate) {
        FixedAsset asset = new FixedAsset(content);
        asset.openingAccumulated = asset.accumulatedDepreciation;
        asset.depreciationStart = YearMonth.from(conversionDate).atDay(1);
        return asset;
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

    /** Trừ khấu hao khi đảo chứng từ khấu hao; không xuống dưới hao mòn lúc nhập số dư đầu kỳ (0 với thẻ ghi tăng). */
    void removeDepreciation(BigDecimal amount) {
        BigDecimal updated = accumulatedDepreciation.subtract(amount);
        if (updated.compareTo(openingAccumulated) < 0) {
            throw new IllegalStateException("Hao mòn lũy kế của thẻ " + code + " xuống dưới mốc đầu kỳ sau khi đảo.");
        }
        this.accumulatedDepreciation = updated;
    }

    /** Có khấu hao đã ghi sổ mà chưa đảo. */
    boolean isDepreciated() {
        return accumulatedDepreciation.compareTo(openingAccumulated) > 0;
    }

    /** Hủy thẻ vì chứng từ ghi tăng hoặc hóa đơn mua sinh ra nó bị đảo; người gọi đã kiểm thẻ chưa khấu hao. */
    void cancel(LocalDate on, UUID docId) {
        if (status != FixedAssetStatus.ACTIVE || isDepreciated()) {
            throw new IllegalStateException("Thẻ " + code + " không còn dùng hoặc đã khấu hao, không hủy được.");
        }
        this.status = FixedAssetStatus.CANCELLED;
        this.cancelledOn = on;
        this.cancelDocId = docId;
    }

    /** Ghi giảm thẻ: cộng khấu hao còn thiếu tới tháng ghi giảm rồi ra khỏi bảng khấu hao (ADR 0070). */
    void dispose(LocalDate on, UUID docId, BigDecimal missingDepreciation) {
        if (status != FixedAssetStatus.ACTIVE) {
            throw new IllegalStateException("Thẻ " + code + " không còn dùng, không ghi giảm được.");
        }
        addDepreciation(missingDepreciation);
        this.status = FixedAssetStatus.DISPOSED;
        this.disposedOn = on;
        this.disposalId = docId;
    }

    /** Đảo chứng từ ghi giảm {@code docId}: thẻ dùng lại với đúng hao mòn trước khi ghi giảm. */
    void restore(UUID docId, BigDecimal missingDepreciation) {
        if (status != FixedAssetStatus.DISPOSED || !docId.equals(disposalId)) {
            throw new IllegalStateException("Thẻ " + code + " không do chứng từ " + docId + " ghi giảm.");
        }
        removeDepreciation(missingDepreciation);
        this.status = FixedAssetStatus.ACTIVE;
        this.disposedOn = null;
        this.disposalId = null;
    }

    /** Khấu hao của tháng {@code period} theo lịch, trừ phần đã ghi sổ. */
    BigDecimal depreciationFor(YearMonth period) {
        return depreciationFor(period, accumulatedDepreciation);
    }

    /** Như {@link #depreciationFor(YearMonth)} nếu hao mòn đã ghi sổ là {@code accumulated}. */
    BigDecimal depreciationFor(YearMonth period, BigDecimal accumulated) {
        return DepreciationSchedule.amountFor(
                originalCost.subtract(openingAccumulated),
                accumulated.subtract(openingAccumulated),
                usefulLifeMonths,
                depreciationStart,
                period);
    }

    public FixedAssetStatus getStatus() {
        return status;
    }

    public @Nullable LocalDate getCancelledOn() {
        return cancelledOn;
    }

    public @Nullable UUID getCancelDocId() {
        return cancelDocId;
    }

    public @Nullable LocalDate getDisposedOn() {
        return disposedOn;
    }

    public @Nullable UUID getDisposalId() {
        return disposalId;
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

    public BigDecimal getOpeningAccumulated() {
        return openingAccumulated;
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

    /** Loại chứng từ của module khác sinh ra thẻ (hóa đơn mua tài sản), nếu có. */
    public @Nullable String getSourceDocType() {
        return sourceDocType;
    }

    public @Nullable UUID getSourceDocId() {
        return sourceDocId;
    }
}
