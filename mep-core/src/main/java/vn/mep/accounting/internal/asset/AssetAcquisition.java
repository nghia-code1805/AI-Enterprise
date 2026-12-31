package vn.mep.accounting.internal.asset;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Chứng từ ghi tăng TSCĐ FA-ACQ, ánh xạ {@code acc.asset_acquisition} (ADR 0038): chứng từ loại {@value #DOCUMENT_TYPE}, số
 * {@code TSCD-<năm>-<6 chữ số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo tổng thanh toán
 * (nguyên giá cộng thuế). Một chứng từ một thẻ; duyệt đủ cấp thì ghi Nợ nguyên giá (và thuế) / Có 331 và tạo thẻ.
 */
@Entity
@Table(schema = "acc", name = "asset_acquisition")
@AuditTrail
public class AssetAcquisition extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "ASSET_ACQUISITION";

    /** Nội dung chứng từ khi lập hoặc sửa. */
    public record Content(
            UUID orgUnitId,
            LocalDate docDate,
            UUID supplierId,
            @Nullable String invoiceNo,
            @Nullable LocalDate invoiceDate,
            String assetCode,
            String assetName,
            UUID assetOrgUnitId,
            String assetAccount,
            String accumulatedAccount,
            String expenseAccount,
            @Nullable String vatAccount,
            BigDecimal cost,
            BigDecimal vatAmount,
            int usefulLifeMonths,
            LocalDate inServiceDate,
            String description) {

        public Content {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(assetCode, "assetCode");
            Objects.requireNonNull(assetName, "assetName");
            Objects.requireNonNull(assetOrgUnitId, "assetOrgUnitId");
            Objects.requireNonNull(assetAccount, "assetAccount");
            Objects.requireNonNull(accumulatedAccount, "accumulatedAccount");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(cost, "cost");
            Objects.requireNonNull(vatAmount, "vatAmount");
            Objects.requireNonNull(inServiceDate, "inServiceDate");
            Objects.requireNonNull(description, "description");
        }
    }

    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Column(name = "invoice_no", length = 50)
    private @Nullable String invoiceNo;

    @Column(name = "invoice_date")
    private @Nullable LocalDate invoiceDate;

    @Column(name = "asset_code", nullable = false, length = 30)
    private String assetCode;

    @Column(name = "asset_name", nullable = false, length = 200)
    private String assetName;

    @Column(name = "asset_org_unit_id", nullable = false)
    private UUID assetOrgUnitId;

    @Column(name = "asset_account", nullable = false, length = 20)
    private String assetAccount;

    @Column(name = "accumulated_account", nullable = false, length = 20)
    private String accumulatedAccount;

    @Column(name = "expense_account", nullable = false, length = 20)
    private String expenseAccount;

    @Column(name = "vat_account", length = 20)
    private @Nullable String vatAccount;

    @Column(name = "cost", nullable = false, precision = 19, scale = 0)
    private BigDecimal cost;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    @Column(name = "useful_life_months", nullable = false)
    private int usefulLifeMonths;

    @Column(name = "in_service_date", nullable = false)
    private LocalDate inServiceDate;

    @Column(name = "description", nullable = false)
    private String description;

    /** Phiếu đảo của chứng từ này, kể cả còn nháp; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable UUID reversedById;

    /** Dành cho JPA. */
    protected AssetAcquisition() {
        this.supplierId = new UUID(0, 0);
        this.assetCode = "";
        this.assetName = "";
        this.assetOrgUnitId = new UUID(0, 0);
        this.assetAccount = "";
        this.accumulatedAccount = "";
        this.expenseAccount = "";
        this.cost = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.inServiceDate = LocalDate.EPOCH;
        this.description = "";
    }

    AssetAcquisition(Content content) {
        super(content.orgUnitId(), content.docDate(), RetentionClass.R10);
        this.supplierId = content.supplierId();
        apply(content);
    }

    /** Phiếu đảo nháp của {@code original}: cùng nội dung, khác ngày và diễn giải. Người gọi đã kiểm chứng từ gốc. */
    static AssetAcquisition reversalOf(AssetAcquisition original, LocalDate docDate, String description) {
        AssetAcquisition reversal = new AssetAcquisition(new Content(
                original.getOrgUnitId(),
                docDate,
                original.supplierId,
                original.invoiceNo,
                original.invoiceDate,
                original.assetCode,
                original.assetName,
                original.assetOrgUnitId,
                original.assetAccount,
                original.accumulatedAccount,
                original.expenseAccount,
                original.vatAccount,
                original.cost,
                original.vatAmount,
                original.usefulLifeMonths,
                original.inServiceDate,
                description));
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "TSCD";
    }

    @Override
    public String permissionBase() {
        return "accounting.asset-acquisition";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.SUPPLIER, supplierId);
    }

    /** Giá trị chọn luồng duyệt theo hạn mức: tổng thanh toán cho nhà cung cấp (nguyên giá cộng thuế). */
    @Override
    public BigDecimal approvalAmount() {
        return payable();
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("supplierId", supplierId);
        content.put("invoiceNo", invoiceNo);
        content.put("invoiceDate", invoiceDate);
        content.put("assetCode", assetCode);
        content.put("assetName", assetName);
        content.put("assetOrgUnitId", assetOrgUnitId);
        content.put("assetAccount", assetAccount);
        content.put("accumulatedAccount", accumulatedAccount);
        content.put("expenseAccount", expenseAccount);
        content.put("vatAccount", vatAccount);
        content.put("cost", cost);
        content.put("vatAmount", vatAmount);
        content.put("usefulLifeMonths", usefulLifeMonths);
        content.put("inServiceDate", inServiceDate);
        content.put("description", description);
        // Chỉ thêm với phiếu đảo: chứng từ đã ghi sổ trước ADR 0070 phải băm ra đúng mã cũ.
        if (getReversalOfId() != null) {
            content.put("reversalOfId", getReversalOfId());
        }
        return content;
    }

    /** Sửa chứng từ nháp. */
    void change(Content content) {
        requireDraft();
        changeOrgUnit(content.orgUnitId());
        changeDocDate(content.docDate());
        this.supplierId = content.supplierId();
        apply(content);
    }

    private void apply(Content content) {
        this.invoiceNo = content.invoiceNo();
        this.invoiceDate = content.invoiceDate();
        this.assetCode = content.assetCode();
        this.assetName = content.assetName();
        this.assetOrgUnitId = content.assetOrgUnitId();
        this.assetAccount = content.assetAccount();
        this.accumulatedAccount = content.accumulatedAccount();
        this.expenseAccount = content.expenseAccount();
        this.vatAccount = content.vatAccount();
        this.cost = Amounts.vnd(content.cost());
        this.vatAmount = Amounts.vnd(content.vatAmount());
        this.usefulLifeMonths = content.usefulLifeMonths();
        this.inServiceDate = content.inServiceDate();
        this.description = content.description();
    }

    /** Tổng phải trả nhà cung cấp: nguyên giá cộng thuế GTGT. */
    BigDecimal payable() {
        return cost.add(vatAmount);
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public @Nullable String getInvoiceNo() {
        return invoiceNo;
    }

    public @Nullable LocalDate getInvoiceDate() {
        return invoiceDate;
    }

    public String getAssetCode() {
        return assetCode;
    }

    public String getAssetName() {
        return assetName;
    }

    public UUID getAssetOrgUnitId() {
        return assetOrgUnitId;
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

    public @Nullable String getVatAccount() {
        return vatAccount;
    }

    public BigDecimal getCost() {
        return cost;
    }

    public BigDecimal getVatAmount() {
        return vatAmount;
    }

    public int getUsefulLifeMonths() {
        return usefulLifeMonths;
    }

    public LocalDate getInServiceDate() {
        return inServiceDate;
    }

    public String getDescription() {
        return description;
    }

    public @Nullable UUID getReversedById() {
        return reversedById;
    }

    void showReversedBy(@Nullable UUID reversalId) {
        this.reversedById = reversalId;
    }
}
