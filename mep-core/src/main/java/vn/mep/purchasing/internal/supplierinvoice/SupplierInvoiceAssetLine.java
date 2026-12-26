package vn.mep.purchasing.internal.supplierinvoice;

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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;
import vn.mep.purchasing.events.SupplierInvoiceRecorded;

/** Dòng tài sản cố định của hóa đơn mua vào (FA-ACQ), ánh xạ {@code pur.supplier_invoice_asset_line}: mỗi dòng thành một thẻ tài sản cố định
 * khi bộ hạch toán ghi sổ (D-17).
 */
@Entity
@Table(schema = "pur", name = "supplier_invoice_asset_line")
@AuditTrail
public class SupplierInvoiceAssetLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng (thuế đã tính theo thuế suất ở ngày hóa đơn). */
    record Content(
            String assetName,
            UUID assetOrgUnitId,
            String assetAccount,
            String accumulatedAccount,
            String expenseAccount,
            int usefulLifeMonths,
            LocalDate inServiceDate,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount) {

        Content {
            Objects.requireNonNull(assetName, "assetName");
            Objects.requireNonNull(assetOrgUnitId, "assetOrgUnitId");
            Objects.requireNonNull(assetAccount, "assetAccount");
            Objects.requireNonNull(accumulatedAccount, "accumulatedAccount");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(inServiceDate, "inServiceDate");
            amount = Amounts.vnd(amount);
            Objects.requireNonNull(vatCategory, "vatCategory");
            vatRate = Amounts.quantity(vatRate);
            vatAmount = Amounts.vnd(vatAmount);
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "supplier_invoice_id", nullable = false, updatable = false)
    private SupplierInvoice invoice;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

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

    @Column(name = "useful_life_months", nullable = false)
    private int usefulLifeMonths;

    @Column(name = "in_service_date", nullable = false)
    private LocalDate inServiceDate;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "vat_category", nullable = false)
    private VatCategory vatCategory;

    @Column(name = "vat_rate", nullable = false, precision = 9, scale = 4)
    private BigDecimal vatRate;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    /** Dành cho JPA. */
    protected SupplierInvoiceAssetLine() {
        this.assetName = "";
        this.assetOrgUnitId = new UUID(0, 0);
        this.assetAccount = "";
        this.accumulatedAccount = "";
        this.expenseAccount = "";
        this.inServiceDate = LocalDate.EPOCH;
        this.amount = BigDecimal.ZERO;
        this.vatCategory = VatCategory.STANDARD;
        this.vatRate = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
    }

    SupplierInvoiceAssetLine(SupplierInvoice invoice, int lineNo, Content content) {
        this();
        this.invoice = Objects.requireNonNull(invoice, "invoice");
        this.lineNo = lineNo;
        change(content);
    }

    @Override
    public String documentType() {
        return SupplierInvoiceRecorded.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return invoice.requireId();
    }

    Content content() {
        return new Content(
                assetName,
                assetOrgUnitId,
                assetAccount,
                accumulatedAccount,
                expenseAccount,
                usefulLifeMonths,
                inServiceDate,
                amount,
                vatCategory,
                vatRate,
                vatAmount);
    }

    void change(Content content) {
        this.assetName = content.assetName();
        this.assetOrgUnitId = content.assetOrgUnitId();
        this.assetAccount = content.assetAccount();
        this.accumulatedAccount = content.accumulatedAccount();
        this.expenseAccount = content.expenseAccount();
        this.usefulLifeMonths = content.usefulLifeMonths();
        this.inServiceDate = content.inServiceDate();
        this.amount = content.amount();
        this.vatCategory = content.vatCategory();
        this.vatRate = content.vatRate();
        this.vatAmount = content.vatAmount();
    }

    public int getLineNo() {
        return lineNo;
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

    public int getUsefulLifeMonths() {
        return usefulLifeMonths;
    }

    public LocalDate getInServiceDate() {
        return inServiceDate;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public VatCategory getVatCategory() {
        return vatCategory;
    }

    public BigDecimal getVatRate() {
        return vatRate;
    }

    public BigDecimal getVatAmount() {
        return vatAmount;
    }

    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("assetName", assetName);
        content.put("assetOrgUnitId", assetOrgUnitId);
        content.put("assetAccount", assetAccount);
        content.put("accumulatedAccount", accumulatedAccount);
        content.put("expenseAccount", expenseAccount);
        content.put("usefulLifeMonths", usefulLifeMonths);
        content.put("inServiceDate", inServiceDate);
        content.put("amount", amount);
        content.put("vatCategory", vatCategory.name());
        content.put("vatRate", vatRate);
        content.put("vatAmount", vatAmount);
        return content;
    }
}
