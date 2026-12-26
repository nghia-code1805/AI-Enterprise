package vn.mep.sales.internal.invoice;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Formula;
import org.jspecify.annotations.Nullable;
import vn.mep.contracts.integration.EInvoiceIssued;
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

    @Column(name = "replaces_id", updatable = false)
    private @Nullable UUID replacesId;

    @Column(name = "replacement_reason", length = 500)
    private @Nullable String replacementReason;

    @Column(name = "agreement_no", length = 50)
    private @Nullable String agreementNo;

    @Column(name = "agreement_date")
    private @Nullable LocalDate agreementDate;

    @Column(name = "tax_date", updatable = false)
    private @Nullable LocalDate taxDate;

    @Column(name = "buyer_name", insertable = false, updatable = false, length = 200)
    private @Nullable String buyerName;

    @Column(name = "buyer_tax_code", insertable = false, updatable = false, length = 20)
    private @Nullable String buyerTaxCode;

    @Column(name = "buyer_address", insertable = false, updatable = false, length = 500)
    private @Nullable String buyerAddress;

    @Column(name = "cancelled_at", insertable = false, updatable = false)
    private @Nullable Instant cancelledAt;

    @Column(name = "cancelled_by", insertable = false, updatable = false)
    private @Nullable UUID cancelledBy;

    @Column(name = "cancel_reason", insertable = false, updatable = false, length = 500)
    private @Nullable String cancelReason;

    /** Hóa đơn thay thế chưa hủy của hóa đơn này, kể cả bản nháp: hóa đơn đã ghi sổ không ghi thêm được cột nào (ADR 0069). */
    @Formula("(select r.id from sal.invoice r where r.replaces_id = id and r.cancelled_at is null)")
    private @Nullable UUID replacementId;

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

    /** Phần riêng của hóa đơn thay thế mà người lập nhập. */
    record ReplacementHeader(
            LocalDate docDate,
            String description,
            String reason,
            @Nullable String agreementNo,
            @Nullable LocalDate agreementDate) {}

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

    /** Hóa đơn nháp thay thế {@code old}: cùng đơn vị, khách hàng và số ngày được nợ (ADR 0069). */
    static SalesInvoice replacementOf(
            SalesInvoice old, LocalDate taxDate, ReplacementHeader header, List<SalesInvoiceLine.Content> lines) {
        SalesInvoice invoice = new SalesInvoice(
                new Header(
                        old.getOrgUnitId(),
                        header.docDate(),
                        old.customerId,
                        old.paymentTermDays,
                        header.description()),
                lines);
        invoice.replacesId = old.requireId();
        invoice.taxDate = taxDate;
        invoice.changeReplacement(header);
        return invoice;
    }

    void changeReplacement(ReplacementHeader header) {
        requireDraft();
        changeDocDate(header.docDate());
        this.description = header.description();
        this.replacementReason = header.reason();
        this.agreementNo = header.agreementNo();
        this.agreementDate = header.agreementDate();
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
        // Chỉ thêm khóa khi có giá trị: mã băm của hóa đơn ghi sổ trước ADR 0069 giữ nguyên.
        if (buyerName != null) {
            content.put("buyerName", buyerName);
            content.put("buyerTaxCode", buyerTaxCode);
            content.put("buyerAddress", buyerAddress);
        }
        if (replacesId != null) {
            content.put("replacesId", replacesId);
            content.put("replacementReason", replacementReason);
            content.put("agreementNo", agreementNo);
            content.put("agreementDate", agreementDate);
            content.put("taxDate", taxDate);
        }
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

    /** Hóa đơn điện tử đã phát hành của chứng từ này, để hóa đơn điều chỉnh, thay thế trỏ về. */
    public EInvoiceIssued issuedEInvoice() {
        return new EInvoiceIssued(
                Objects.requireNonNull(einvoiceSeries, "einvoiceSeries"),
                Objects.requireNonNull(einvoiceNo, "einvoiceNo"),
                Objects.requireNonNull(einvoiceDate, "einvoiceDate"),
                einvoiceLookupCode);
    }

    /** Hóa đơn cũ mà hóa đơn này thay thế; trống là hóa đơn thường. */
    public @Nullable UUID getReplacesId() {
        return replacesId;
    }

    public @Nullable String getReplacementReason() {
        return replacementReason;
    }

    public @Nullable String getAgreementNo() {
        return agreementNo;
    }

    public @Nullable LocalDate getAgreementDate() {
        return agreementDate;
    }

    /** Ngày tra thuế suất của hóa đơn thay thế: ngày của hóa đơn đầu tiên trong chuỗi. */
    public @Nullable LocalDate getTaxDate() {
        return taxDate;
    }

    /** Hóa đơn thay thế đang có của hóa đơn này, kể cả bản nháp. */
    public @Nullable UUID getReplacementId() {
        return replacementId;
    }

    public @Nullable String getBuyerName() {
        return buyerName;
    }

    public @Nullable String getBuyerTaxCode() {
        return buyerTaxCode;
    }

    public @Nullable String getBuyerAddress() {
        return buyerAddress;
    }

    public @Nullable Instant getCancelledAt() {
        return cancelledAt;
    }

    public @Nullable UUID getCancelledBy() {
        return cancelledBy;
    }

    public @Nullable String getCancelReason() {
        return cancelReason;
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
