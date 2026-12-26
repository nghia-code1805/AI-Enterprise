package vn.mep.purchasing.internal.supplierinvoice;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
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

/** Dòng dịch vụ của hóa đơn mua vào (PUR-SVC), ánh xạ {@code pur.supplier_invoice_service_line}: không qua kho, chi phí vào tài khoản và đơn vị
 * của từng dòng.
 */
@Entity
@Table(schema = "pur", name = "supplier_invoice_service_line")
@AuditTrail
public class SupplierInvoiceServiceLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng (thuế đã tính theo thuế suất ở ngày hóa đơn). */
    record Content(
            String description,
            ServiceLinePurpose purpose,
            @Nullable String expenseAccount,
            @Nullable UUID expenseOrgUnitId,
            @Nullable LandedCostBasis basis,
            List<LandedCostAllocation.Content> allocations,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount) {

        Content {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(purpose, "purpose");
            allocations = List.copyOf(allocations);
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

    @Column(name = "description", nullable = false, length = 500)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false)
    private ServiceLinePurpose purpose;

    @Column(name = "expense_account", length = 20)
    private @Nullable String expenseAccount;

    @Column(name = "expense_org_unit_id")
    private @Nullable UUID expenseOrgUnitId;

    @Enumerated(EnumType.STRING)
    @Column(name = "allocation_basis")
    private @Nullable LandedCostBasis basis;

    @OneToMany(mappedBy = "serviceLine", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<LandedCostAllocation> allocations = new ArrayList<>();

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
    protected SupplierInvoiceServiceLine() {
        this.description = "";
        this.purpose = ServiceLinePurpose.EXPENSE;
        this.amount = BigDecimal.ZERO;
        this.vatCategory = VatCategory.STANDARD;
        this.vatRate = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
    }

    SupplierInvoiceServiceLine(SupplierInvoice invoice, int lineNo, Content content) {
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
                description,
                purpose,
                expenseAccount,
                expenseOrgUnitId,
                basis,
                sortedAllocations().stream().map(LandedCostAllocation::content).toList(),
                amount,
                vatCategory,
                vatRate,
                vatAmount);
    }

    void change(Content content) {
        this.description = content.description();
        this.purpose = content.purpose();
        this.expenseAccount = content.expenseAccount();
        this.expenseOrgUnitId = content.expenseOrgUnitId();
        this.basis = content.basis();
        SupplierInvoice.replace(
                allocations,
                sortedAllocations(),
                content.allocations(),
                LandedCostAllocation::change,
                (no, part) -> new LandedCostAllocation(invoice, this, no, part));
        this.amount = content.amount();
        this.vatCategory = content.vatCategory();
        this.vatRate = content.vatRate();
        this.vatAmount = content.vatAmount();
    }

    public int getLineNo() {
        return lineNo;
    }

    public String getDescription() {
        return description;
    }

    public ServiceLinePurpose getPurpose() {
        return purpose;
    }

    public @Nullable LandedCostBasis getBasis() {
        return basis;
    }

    /** Các phần chia cho lần nhận; trống khi là dòng chi phí. */
    public List<LandedCostAllocation> sortedAllocations() {
        List<LandedCostAllocation> sorted = new ArrayList<>(allocations);
        sorted.sort(Comparator.comparingInt(LandedCostAllocation::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    public @Nullable String getExpenseAccount() {
        return expenseAccount;
    }

    public @Nullable UUID getExpenseOrgUnitId() {
        return expenseOrgUnitId;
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
        content.put("description", description);
        content.put("expenseAccount", expenseAccount);
        content.put("expenseOrgUnitId", expenseOrgUnitId);
        content.put("amount", amount);
        content.put("vatCategory", vatCategory.name());
        content.put("vatRate", vatRate);
        content.put("vatAmount", vatAmount);
        // Chỉ thêm khóa ở dòng chi phí mua hàng: mã băm của hóa đơn dịch vụ đã ghi sổ không đổi (ADR 0044).
        if (purpose == ServiceLinePurpose.LANDED_COST) {
            content.put("purpose", purpose.name());
            content.put("basis", String.valueOf(basis));
            content.put(
                    "allocations",
                    sortedAllocations().stream()
                            .map(LandedCostAllocation::contentForHash)
                            .toList());
        }
        return content;
    }
}
