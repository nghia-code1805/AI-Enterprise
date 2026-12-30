package vn.mep.sales.internal.invoice;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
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
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.hibernate.annotations.Formula;
import org.jspecify.annotations.Nullable;
import vn.mep.contracts.integration.EInvoiceIssued;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.sales.events.SalesInvoiceIssued;
import vn.mep.sales.internal.delivery.DeliveryLineRepository;

/**
 * Hóa đơn bán, ánh xạ {@code sal.invoice}: chứng từ loại {@value SalesInvoiceIssued#DOCUMENT_TYPE}, số {@code HDB-…} cấp khi duyệt,
 * lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo tổng thanh toán. Hóa đơn thu nhập khác ({@link InvoiceKind}) chỉ khác ở
 * dòng và bút toán.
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

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private InvoiceKind kind = InvoiceKind.GOODS;

    /** Đơn bán, phiếu xuất, ngày giao theo dòng giao hàng; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private Map<UUID, DeliveryLineRepository.Origin> deliveries = Map.of();

    /** Vì sao phát hành lỗi; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable EInvoiceFailure einvoiceFailure;

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<SalesInvoiceLine> lines = new ArrayList<>();

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<InvoiceIncomeLine> incomeLines = new ArrayList<>();

    /** Các dòng của một hóa đơn: chỉ một trong hai danh sách có phần tử, theo {@link InvoiceKind}. */
    record Body(List<SalesInvoiceLine.Content> goods, List<InvoiceIncomeLine.Content> income) {

        static Body goods(List<SalesInvoiceLine.Content> lines) {
            return new Body(lines, List.of());
        }

        static Body income(List<InvoiceIncomeLine.Content> lines) {
            return new Body(List.of(), lines);
        }

        private BigDecimal amount() {
            return sum(Stream.concat(
                    goods.stream().map(SalesInvoiceLine.Content::amount),
                    income.stream().map(InvoiceIncomeLine.Content::amount)));
        }

        private BigDecimal vatAmount() {
            return sum(Stream.concat(
                    goods.stream().map(SalesInvoiceLine.Content::vatAmount),
                    income.stream().map(InvoiceIncomeLine.Content::vatAmount)));
        }

        private static BigDecimal sum(Stream<BigDecimal> amounts) {
            return Amounts.vnd(amounts.reduce(BigDecimal.ZERO, BigDecimal::add));
        }
    }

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

    SalesInvoice(InvoiceKind kind, Header header, Body body) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.kind = kind;
        this.customerId = header.customerId();
        this.description = header.description();
        this.paymentTermDays = header.paymentTermDays();
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(body);
    }

    /** Hóa đơn nháp thay thế {@code old}: cùng loại, đơn vị, khách hàng và số ngày được nợ (ADR 0069). */
    static SalesInvoice replacementOf(SalesInvoice old, LocalDate taxDate, ReplacementHeader header, Body body) {
        SalesInvoice invoice = new SalesInvoice(
                old.kind,
                new Header(
                        old.getOrgUnitId(),
                        header.docDate(),
                        old.customerId,
                        old.paymentTermDays,
                        header.description()),
                body);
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

    @Override
    public String permissionBase() {
        return "sales.invoice";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.CUSTOMER, customerId);
    }

    /** Hóa đơn thay thế đảo một chứng từ đã ghi sổ nên đòi hai lớp ở mọi cấp (TK-161). */
    @Override
    public boolean approvalNeedsStepUp() {
        return replacesId != null;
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
        if (kind != InvoiceKind.GOODS) {
            content.put("kind", kind.name());
            content.put(
                    "incomeLines",
                    sortedIncomeLines().stream()
                            .map(InvoiceIncomeLine::contentForHash)
                            .toList());
        }
        return content;
    }

    public InvoiceKind getKind() {
        return kind;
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
    /** Lần giao của một dòng hóa đơn; chỉ có trên hóa đơn service trả ra. */
    DeliveryLineRepository.Origin delivery(UUID deliveryLineId) {
        return Objects.requireNonNull(deliveries.get(deliveryLineId), "delivery");
    }

    void showDeliveries(Map<UUID, DeliveryLineRepository.Origin> found) {
        this.deliveries = Map.copyOf(found);
    }

    public @Nullable EInvoiceFailure getEinvoiceFailure() {
        return einvoiceFailure;
    }

    void showFailure(@Nullable EInvoiceFailure failure) {
        this.einvoiceFailure = failure;
    }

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

    /** Dòng ghi tay, chỉ hóa đơn thu nhập khác có. */
    public List<InvoiceIncomeLine> sortedIncomeLines() {
        List<InvoiceIncomeLine> sorted = new ArrayList<>(incomeLines);
        sorted.sort(Comparator.comparingInt(InvoiceIncomeLine::getLineNo));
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
    void replaceLines(Body body) {
        requireDraft();
        merge(
                lines,
                sortedLines(),
                body.goods(),
                SalesInvoiceLine::change,
                (no, line) -> new SalesInvoiceLine(this, no, line));
        merge(
                incomeLines,
                sortedIncomeLines(),
                body.income(),
                InvoiceIncomeLine::change,
                (no, line) -> new InvoiceIncomeLine(this, no, line));
        this.amount = body.amount();
        this.vatAmount = body.vatAmount();
        this.totalAmount = amount.add(vatAmount);
    }

    /** Sửa dòng có sẵn theo thứ tự, thêm dòng thiếu, bỏ dòng thừa. */
    private static <L, C> void merge(
            List<L> lines,
            List<L> current,
            List<C> contents,
            BiConsumer<L, C> change,
            BiFunction<Integer, C, L> create) {
        for (int i = 0; i < contents.size(); i++) {
            if (i < current.size()) {
                change.accept(current.get(i), contents.get(i));
            } else {
                lines.add(create.apply(i + 1, contents.get(i)));
            }
        }
        for (int i = contents.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }
}
