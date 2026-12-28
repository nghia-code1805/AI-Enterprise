package vn.mep.purchasing.internal.creditnote;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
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
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.purchasing.events.SupplierCreditNoteRecorded;

/**
 * Chứng từ giảm công nợ nhà cung cấp, ánh xạ {@code pur.supplier_credit_note}: loại {@value SupplierCreditNoteRecorded#DOCUMENT_TYPE}, số
 * {@code GCN-…} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo tổng giảm. Hóa đơn gốc và loại không đổi sau
 * khi lập; đơn vị và nhà cung cấp chép từ hóa đơn.
 */
@Entity
@Table(schema = "pur", name = "supplier_credit_note")
@AuditTrail
public class SupplierCreditNote extends DocumentEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private SupplierCreditNoteKind kind;

    @Column(name = "supplier_invoice_id", nullable = false, updatable = false)
    private UUID supplierInvoiceId;

    @Column(name = "supplier_id", nullable = false, updatable = false)
    private UUID supplierId;

    @Column(name = "invoice_series", length = 20)
    private @Nullable String invoiceSeries;

    @Column(name = "invoice_no", nullable = false, length = 50)
    private String invoiceNo;

    @Column(name = "invoice_date", nullable = false)
    private LocalDate invoiceDate;

    @Column(name = "description", nullable = false)
    private String description;

    @Column(name = "provisional_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal provisionalAmount;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalAmount;

    @OneToMany(mappedBy = "note", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<SupplierCreditNoteLine> lines = new ArrayList<>();

    /** Phiếu đảo của chứng từ này, kể cả còn nháp; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable UUID reversedById;

    /** Cảnh báo không chặn; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private List<String> warnings = List.of();

    /** Phần sửa được của đầu chứng từ. */
    record Header(
            LocalDate docDate,
            @Nullable String invoiceSeries,
            String invoiceNo,
            LocalDate invoiceDate,
            String description) {

        Header {
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(invoiceNo, "invoiceNo");
            Objects.requireNonNull(invoiceDate, "invoiceDate");
            Objects.requireNonNull(description, "description");
        }
    }

    protected SupplierCreditNote() {
        this.kind = SupplierCreditNoteKind.RETURN;
        this.supplierInvoiceId = new UUID(0, 0);
        this.supplierId = new UUID(0, 0);
        this.invoiceNo = "";
        this.invoiceDate = LocalDate.EPOCH;
        this.description = "";
        this.provisionalAmount = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
    }

    SupplierCreditNote(
            SupplierCreditNoteKind kind,
            UUID supplierInvoiceId,
            UUID supplierId,
            UUID orgUnitId,
            Header header,
            List<SupplierCreditNoteLine.Content> contents) {
        super(orgUnitId, header.docDate(), RetentionClass.R10);
        this.kind = Objects.requireNonNull(kind, "kind");
        this.supplierInvoiceId = Objects.requireNonNull(supplierInvoiceId, "supplierInvoiceId");
        this.supplierId = Objects.requireNonNull(supplierId, "supplierId");
        this.invoiceSeries = header.invoiceSeries();
        this.invoiceNo = header.invoiceNo();
        this.invoiceDate = header.invoiceDate();
        this.description = header.description();
        this.provisionalAmount = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(contents);
    }

    /** Phiếu đảo nháp của {@code original}: chép nguyên nội dung. */
    static SupplierCreditNote reversalOf(SupplierCreditNote original, LocalDate docDate, String description) {
        SupplierCreditNote reversal = new SupplierCreditNote(
                original.kind,
                original.supplierInvoiceId,
                original.supplierId,
                original.getOrgUnitId(),
                new Header(docDate, original.invoiceSeries, original.invoiceNo, original.invoiceDate, description),
                original.sortedLines().stream()
                        .map(SupplierCreditNoteLine::content)
                        .toList());
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return SupplierCreditNoteRecorded.DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "GCN";
    }

    @Override
    public String permissionBase() {
        return "purchasing.supplier-credit-note";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.SUPPLIER, supplierId);
    }

    @Override
    public String amountPermission() {
        return "purchasing.price:read";
    }

    @Override
    public BigDecimal approvalAmount() {
        return totalAmount;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("kind", kind.name());
        content.put("supplierInvoiceId", supplierInvoiceId);
        content.put("supplierId", supplierId);
        content.put("invoiceSeries", invoiceSeries);
        content.put("invoiceNo", invoiceNo);
        content.put("invoiceDate", invoiceDate);
        content.put("description", description);
        content.put("provisionalAmount", Amounts.vnd(provisionalAmount));
        content.put("amount", Amounts.vnd(amount));
        content.put("vatAmount", Amounts.vnd(vatAmount));
        content.put("totalAmount", Amounts.vnd(totalAmount));
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "lines",
                sortedLines().stream()
                        .map(SupplierCreditNoteLine::contentForHash)
                        .toList());
        return content;
    }

    public SupplierCreditNoteKind getKind() {
        return kind;
    }

    public UUID getSupplierInvoiceId() {
        return supplierInvoiceId;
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

    public String getDescription() {
        return description;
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

    public @Nullable UUID getReversedById() {
        return reversedById;
    }

    void showReversedBy(@Nullable UUID reversalId) {
        this.reversedById = reversalId;
    }

    public List<String> getWarnings() {
        return warnings;
    }

    void showWarnings(List<String> found) {
        this.warnings = List.copyOf(found);
    }

    public List<SupplierCreditNoteLine> sortedLines() {
        List<SupplierCreditNoteLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(SupplierCreditNoteLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void changeHeader(Header header) {
        requireDraft();
        changeDocDate(header.docDate());
        this.invoiceSeries = header.invoiceSeries();
        this.invoiceNo = header.invoiceNo();
        this.invoiceDate = header.invoiceDate();
        this.description = header.description();
    }

    /** Thay cả bộ dòng của bản nháp (theo vị trí) rồi tính lại tổng. */
    void replaceLines(List<SupplierCreditNoteLine.Content> contents) {
        requireDraft();
        List<SupplierCreditNoteLine> current = sortedLines();
        for (int i = 0; i < contents.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(contents.get(i));
            } else {
                lines.add(new SupplierCreditNoteLine(this, i + 1, contents.get(i)));
            }
        }
        for (int i = contents.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.provisionalAmount = sum(contents, SupplierCreditNoteLine.Content::provisionalAmount);
        this.amount = sum(contents, SupplierCreditNoteLine.Content::amount);
        this.vatAmount = sum(contents, SupplierCreditNoteLine.Content::vatAmount);
        this.totalAmount = amount.add(vatAmount);
    }

    private static BigDecimal sum(
            List<SupplierCreditNoteLine.Content> contents, Function<SupplierCreditNoteLine.Content, BigDecimal> part) {
        return Amounts.vnd(contents.stream().map(part).reduce(BigDecimal.ZERO, BigDecimal::add));
    }
}
