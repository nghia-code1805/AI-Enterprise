package vn.mep.purchasing.internal.supplierinvoice;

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
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.purchasing.events.SupplierInvoiceRecorded;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;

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

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<SupplierInvoiceServiceLine> serviceLines = new ArrayList<>();

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<SupplierInvoiceAssetLine> assetLines = new ArrayList<>();

    /** Phiếu đảo của hóa đơn này, kể cả còn nháp; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable UUID reversedById;

    /** Cảnh báo không chặn; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private List<String> warnings = List.of();

    /** Các lần nhận hàng mà hóa đơn nhắc tới, theo id; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private Map<UUID, GoodsReceiptLine> receipts = Map.of();

    /** Các dòng đã kiểm của hóa đơn; chỉ danh sách của đúng loại hóa đơn có phần tử. */
    record Details(
            List<SupplierInvoiceLine.Content> goods,
            List<SupplierInvoiceServiceLine.Content> services,
            List<SupplierInvoiceAssetLine.Content> assets) {

        Details {
            goods = List.copyOf(goods);
            services = List.copyOf(services);
            assets = List.copyOf(assets);
        }

        BigDecimal amount() {
            return Stream.of(
                            goods.stream().map(SupplierInvoiceLine.Content::amount),
                            services.stream().map(SupplierInvoiceServiceLine.Content::amount),
                            assets.stream().map(SupplierInvoiceAssetLine.Content::amount))
                    .flatMap(amounts -> amounts)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        BigDecimal vatAmount() {
            return Stream.of(
                            goods.stream().map(SupplierInvoiceLine.Content::vatAmount),
                            services.stream().map(SupplierInvoiceServiceLine.Content::vatAmount),
                            assets.stream().map(SupplierInvoiceAssetLine.Content::vatAmount))
                    .flatMap(amounts -> amounts)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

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

    SupplierInvoice(SupplierInvoiceKind kind, Header header, Details details) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.kind = Objects.requireNonNull(kind, "kind");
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
        replaceDetails(details);
    }

    /** Phiếu đảo nháp của {@code original}: chép nguyên nội dung, cả số hóa đơn và giá tạm (ADR 0068). */
    static SupplierInvoice reversalOf(SupplierInvoice original, LocalDate docDate, String description) {
        SupplierInvoice reversal = new SupplierInvoice(
                original.kind,
                new Header(
                        original.getOrgUnitId(),
                        docDate,
                        original.supplierId,
                        original.invoiceSeries,
                        original.invoiceNo,
                        original.invoiceDate,
                        original.dueDate,
                        description),
                new Details(
                        original.sortedLines().stream()
                                .map(SupplierInvoiceLine::content)
                                .toList(),
                        original.sortedServiceLines().stream()
                                .map(SupplierInvoiceServiceLine::content)
                                .toList(),
                        original.sortedAssetLines().stream()
                                .map(SupplierInvoiceAssetLine::content)
                                .toList()));
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return SupplierInvoiceRecorded.DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "HDMV";
    }

    @Override
    public String permissionBase() {
        return "purchasing.supplier-invoice";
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
        // Chỉ thêm khóa khi có dòng: mã băm của hóa đơn hàng hóa đã ghi sổ không đổi (ADR 0044).
        if (!serviceLines.isEmpty()) {
            content.put(
                    "serviceLines",
                    sortedServiceLines().stream()
                            .map(SupplierInvoiceServiceLine::contentForHash)
                            .toList());
        }
        if (!assetLines.isEmpty()) {
            content.put(
                    "assetLines",
                    sortedAssetLines().stream()
                            .map(SupplierInvoiceAssetLine::contentForHash)
                            .toList());
        }
        if (getReversalOfId() != null) {
            content.put("reversalOfId", getReversalOfId());
        }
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

    /** Lần nhận hàng của một dòng hoặc một phần chi phí mua hàng; chỉ có ở hóa đơn do service trả ra. */
    public GoodsReceiptLine receipt(UUID receiptLineId) {
        return Objects.requireNonNull(receipts.get(receiptLineId), "receipt");
    }

    void showReceipts(Map<UUID, GoodsReceiptLine> found) {
        this.receipts = Map.copyOf(found);
    }

    public List<SupplierInvoiceLine> sortedLines() {
        List<SupplierInvoiceLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(SupplierInvoiceLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    public List<SupplierInvoiceServiceLine> sortedServiceLines() {
        List<SupplierInvoiceServiceLine> sorted = new ArrayList<>(serviceLines);
        sorted.sort(Comparator.comparingInt(SupplierInvoiceServiceLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /** Mọi phần chi phí mua hàng của hóa đơn dịch vụ. */
    public List<LandedCostAllocation> landedCosts() {
        return sortedServiceLines().stream()
                .flatMap(line -> line.sortedAllocations().stream())
                .toList();
    }

    public List<SupplierInvoiceAssetLine> sortedAssetLines() {
        List<SupplierInvoiceAssetLine> sorted = new ArrayList<>(assetLines);
        sorted.sort(Comparator.comparingInt(SupplierInvoiceAssetLine::getLineNo));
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

    /** Thay cả bộ dòng của bản nháp (theo vị trí) rồi tính lại tổng. */
    void replaceDetails(Details details) {
        requireDraft();
        replace(
                lines,
                sortedLines(),
                details.goods(),
                SupplierInvoiceLine::change,
                (no, content) -> new SupplierInvoiceLine(this, no, content));
        replace(
                serviceLines,
                sortedServiceLines(),
                details.services(),
                SupplierInvoiceServiceLine::change,
                (no, content) -> new SupplierInvoiceServiceLine(this, no, content));
        replace(
                assetLines,
                sortedAssetLines(),
                details.assets(),
                SupplierInvoiceAssetLine::change,
                (no, content) -> new SupplierInvoiceAssetLine(this, no, content));
        this.provisionalAmount = Amounts.vnd(details.goods().stream()
                .map(SupplierInvoiceLine.Content::provisionalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        this.amount = Amounts.vnd(details.amount());
        this.vatAmount = Amounts.vnd(details.vatAmount());
        this.totalAmount = amount.add(vatAmount);
    }

    static <L, C> void replace(
            List<L> owned,
            List<L> current,
            List<C> contents,
            BiConsumer<L, C> change,
            BiFunction<Integer, C, L> create) {
        for (int i = 0; i < contents.size(); i++) {
            if (i < current.size()) {
                change.accept(current.get(i), contents.get(i));
            } else {
                owned.add(create.apply(i + 1, contents.get(i)));
            }
        }
        for (int i = contents.size(); i < current.size(); i++) {
            owned.remove(current.get(i));
        }
    }
}
