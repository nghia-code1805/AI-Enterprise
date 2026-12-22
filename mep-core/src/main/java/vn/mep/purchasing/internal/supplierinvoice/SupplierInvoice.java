package vn.mep.purchasing.internal.supplierinvoice;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.purchasing.events.SupplierInvoiceRecorded;

/**
 * Hóa đơn mua vào, ánh xạ {@code pur.supplier_invoice}: chứng từ loại {@value SupplierInvoiceRecorded#DOCUMENT_TYPE}, số
 * {@code HDMV-…} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo tổng phải trả. Lệch giá vượt
 * dung sai đòi thêm một cấp duyệt ({@link #extraApprovalLevels()}), đặt lúc trình.
 */
@Entity
@Table(schema = "pur", name = "supplier_invoice")
@AuditTrail
public class SupplierInvoice extends DocumentEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private SupplierInvoiceKind kind;

    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Column(name = "invoice_series", length = 20)
    private @Nullable String invoiceSeries;

    @Column(name = "invoice_no", nullable = false, length = 50)
    private String invoiceNo;

    @Column(name = "invoice_date", nullable = false)
    private LocalDate invoiceDate;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "description", nullable = false)
    private String description;

    @Column(name = "price_variance", nullable = false)
    private boolean priceVariance;

    @Column(name = "extra_approval_levels", nullable = false)
    private int extraApprovalLevels;

    @Column(name = "provisional_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal provisionalAmount;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalAmount;

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<SupplierInvoiceLine> lines = new ArrayList<>();

    /** Phần đầu của hóa đơn khi lập hoặc sửa. */
    record Header(
            UUID orgUnitId,
            LocalDate docDate,
            UUID supplierId,
            @Nullable String invoiceSeries,
            String invoiceNo,
            LocalDate invoiceDate,
            LocalDate dueDate,
            String description) {

        Header {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(invoiceNo, "invoiceNo");
            Objects.requireNonNull(invoiceDate, "invoiceDate");
            Objects.requireNonNull(dueDate, "dueDate");
            Objects.requireNonNull(description, "description");
        }
    }

    protected SupplierInvoice() {
        this.kind = SupplierInvoiceKind.GOODS;
        this.supplierId = new UUID(0, 0);
        this.invoiceNo = "";
        this.invoiceDate = LocalDate.EPOCH;
        this.dueDate = LocalDate.EPOCH;
        this.description = "";
        this.provisionalAmount = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
    }

    SupplierInvoice(Header header, List<SupplierInvoiceLine.Content> lines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.kind = SupplierInvoiceKind.GOODS;
        this.provisionalAmount = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
        this.supplierId = header.supplierId();
        this.invoiceNo = header.invoiceNo();
        this.invoiceDate = header.invoiceDate();
        this.dueDate = header.dueDate();
        this.description = header.description();
        applyHeader(header);
        replaceLines(lines);
    }

    @Override
    public String documentType() {
        return SupplierInvoiceRecorded.DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "HDMV";
    }

    /** Giá trị chọn luồng duyệt: tổng phải trả (sau thuế). */
    @Override
    public BigDecimal approvalAmount() {
        return totalAmount;
    }

    @Override
    public int extraApprovalLevels() {
        return extraApprovalLevels;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("kind", kind.name());
        content.put("supplierId", supplierId);
        content.put("invoiceSeries", invoiceSeries);
        content.put("invoiceNo", invoiceNo);
        content.put("invoiceDate", invoiceDate);
        content.put("dueDate", dueDate);
        content.put("description", description);
        content.put("provisionalAmount", provisionalAmount);
        content.put("amount", amount);
        content.put("vatAmount", vatAmount);
        content.put("totalAmount", totalAmount);
        content.put(
                "lines",
                sortedLines().stream().map(SupplierInvoiceLine::contentForHash).toList());
        return content;
    }

    public SupplierInvoiceKind getKind() {
        return kind;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public @Nullable String getInvoiceSeries() {
        return invoiceSeries;
    }

    public String getInvoiceNo() {
        return invoiceNo;
    }

    public LocalDate getInvoiceDate() {
        return invoiceDate;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public String getDescription() {
        return description;
    }

    public boolean isPriceVariance() {
        return priceVariance;
    }

    public BigDecimal getProvisionalAmount() {
        return provisionalAmount;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getVatAmount() {
        return vatAmount;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public List<SupplierInvoiceLine> sortedLines() {
        List<SupplierInvoiceLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(SupplierInvoiceLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void changeHeader(Header header) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        applyHeader(header);
        this.priceVariance = false;
        this.extraApprovalLevels = 0;
    }

    /** Đặt dấu lệch giá và số cấp duyệt thêm lúc trình; chỉ khi còn nháp. */
    void decidePriceVariance(boolean variance) {
        requireDraft();
        this.priceVariance = variance;
        this.extraApprovalLevels = variance ? 1 : 0;
    }

    private void applyHeader(Header header) {
        this.supplierId = header.supplierId();
        this.invoiceSeries = header.invoiceSeries();
        this.invoiceNo = header.invoiceNo();
        this.invoiceDate = header.invoiceDate();
        this.dueDate = header.dueDate();
        this.description = header.description();
    }

    /** Thay cả bộ dòng của bản nháp rồi tính lại tổng. */
    void replaceLines(List<SupplierInvoiceLine.Content> newLines) {
        requireDraft();
        List<SupplierInvoiceLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new SupplierInvoiceLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.provisionalAmount = Amounts.vnd(newLines.stream()
                .map(SupplierInvoiceLine.Content::provisionalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        this.amount = Amounts.vnd(
                newLines.stream().map(SupplierInvoiceLine.Content::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        this.vatAmount = Amounts.vnd(
                newLines.stream().map(SupplierInvoiceLine.Content::vatAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        this.totalAmount = amount.add(vatAmount);
    }
}
