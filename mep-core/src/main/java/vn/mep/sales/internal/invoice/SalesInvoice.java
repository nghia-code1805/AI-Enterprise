package vn.mep.sales.internal.invoice;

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
import vn.mep.sales.events.SalesInvoiceIssued;

/**
 * Hóa đơn bán, ánh xạ {@code sal.invoice}: chứng từ loại {@value SalesInvoiceIssued#DOCUMENT_TYPE}, số {@code HDB-…} cấp khi duyệt,
 * lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo tổng thanh toán.
 * <p>
 * Các cột {@code einvoice_*} và hạn thu đổi <b>sau khi duyệt</b> nên ghi bằng JDBC ở {@link EInvoiceState} ({@code updatable = false} ở
 * đây): ghi qua JPA thì listener của khung thêm dòng {@code EDIT} vào lịch sử của hóa đơn đã duyệt.
 */
@Entity
@Table(schema = "sal", name = "invoice")
@AuditTrail
public class SalesInvoice extends DocumentEntity {

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "description", nullable = false)
    private String description;

    @Column(name = "payment_term_days", nullable = false)
    private int paymentTermDays;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "einvoice_status", insertable = false, updatable = false)
    private @Nullable EInvoiceStatus einvoiceStatus;

    @Column(name = "einvoice_job_id", insertable = false, updatable = false)
    private @Nullable UUID einvoiceJobId;

    @Column(name = "einvoice_series", insertable = false, updatable = false, length = 20)
    private @Nullable String einvoiceSeries;

    @Column(name = "einvoice_no", insertable = false, updatable = false, length = 20)
    private @Nullable String einvoiceNo;

    @Column(name = "einvoice_date", insertable = false, updatable = false)
    private @Nullable LocalDate einvoiceDate;

    @Column(name = "einvoice_lookup_code", insertable = false, updatable = false, length = 50)
    private @Nullable String einvoiceLookupCode;

    @Column(name = "einvoice_error", insertable = false, updatable = false, length = 500)
    private @Nullable String einvoiceError;

    @Column(name = "due_date", insertable = false, updatable = false)
    private @Nullable LocalDate dueDate;

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<SalesInvoiceLine> lines = new ArrayList<>();

    /** Phần đầu của hóa đơn khi lập hoặc sửa. */
    record Header(UUID orgUnitId, LocalDate docDate, UUID customerId, int paymentTermDays, String description) {

        Header {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(description, "description");
        }
    }

    protected SalesInvoice() {
        this.customerId = new UUID(0, 0);
        this.description = "";
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
    }

    SalesInvoice(Header header, List<SalesInvoiceLine.Content> lines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.customerId = header.customerId();
        this.description = header.description();
        this.paymentTermDays = header.paymentTermDays();
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(lines);
    }

    @Override
    public String documentType() {
        return SalesInvoiceIssued.DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "HDB";
    }

    /** Giá trị chọn luồng duyệt: tổng thanh toán. */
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
        content.put("customerId", customerId);
        content.put("description", description);
        content.put("paymentTermDays", paymentTermDays);
        content.put("amount", amount);
        content.put("vatAmount", vatAmount);
        content.put("totalAmount", totalAmount);
        content.put("einvoiceSeries", einvoiceSeries);
        content.put("einvoiceNo", einvoiceNo);
        content.put("einvoiceDate", einvoiceDate);
        content.put("dueDate", dueDate);
        content.put(
                "lines",
                sortedLines().stream().map(SalesInvoiceLine::contentForHash).toList());
        return content;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public String getDescription() {
        return description;
    }

    public int getPaymentTermDays() {
        return paymentTermDays;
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

    public @Nullable EInvoiceStatus getEinvoiceStatus() {
        return einvoiceStatus;
    }

    public @Nullable UUID getEinvoiceJobId() {
        return einvoiceJobId;
    }

    public @Nullable String getEinvoiceSeries() {
        return einvoiceSeries;
    }

    public @Nullable String getEinvoiceNo() {
        return einvoiceNo;
    }

    public @Nullable LocalDate getEinvoiceDate() {
        return einvoiceDate;
    }

    public @Nullable String getEinvoiceLookupCode() {
        return einvoiceLookupCode;
    }

    public @Nullable String getEinvoiceError() {
        return einvoiceError;
    }

    public @Nullable LocalDate getDueDate() {
        return dueDate;
    }

    public List<SalesInvoiceLine> sortedLines() {
        List<SalesInvoiceLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(SalesInvoiceLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void changeHeader(Header header) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.customerId = header.customerId();
        this.description = header.description();
        this.paymentTermDays = header.paymentTermDays();
    }

    /** Thay cả bộ dòng của bản nháp rồi tính lại tổng. */
    void replaceLines(List<SalesInvoiceLine.Content> newLines) {
        requireDraft();
        List<SalesInvoiceLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new SalesInvoiceLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.amount = Amounts.vnd(
                newLines.stream().map(SalesInvoiceLine.Content::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        this.vatAmount = Amounts.vnd(
                newLines.stream().map(SalesInvoiceLine.Content::vatAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        this.totalAmount = amount.add(vatAmount);
    }
}
