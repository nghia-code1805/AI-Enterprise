package vn.mep.sales.internal.returns;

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
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.sales.events.SalesReturned;
import vn.mep.sales.internal.invoice.EInvoiceFailure;
import vn.mep.sales.internal.invoice.EInvoiceStatus;

/**
 * Hàng bán bị trả lại hoặc giảm giá sau bán, ánh xạ {@code sal.sales_return}: chứng từ loại {@value SalesReturned#DOCUMENT_TYPE}, số
 * {@code TL-…} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo tổng giảm. Của đúng một hóa đơn đã phát
 * hành. Các cột {@code einvoice_*} (hóa đơn điều chỉnh) ghi bằng JDBC ở {@code EInvoiceState}, như hóa đơn bán.
 */
@Entity
@Table(schema = "sal", name = "sales_return")
@AuditTrail
public class SalesReturn extends DocumentEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private SalesReturnKind kind;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "warehouse_id")
    private @Nullable UUID warehouseId;

    @Column(name = "reason", nullable = false)
    private String reason;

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

    /** Số đã về kho theo dòng; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private Map<UUID, BigDecimal> received = Map.of();

    /** Vì sao phát hành lỗi; service điền khi trả ra ngoài, không phải cột. */
    @Transient
    private @Nullable EInvoiceFailure einvoiceFailure;

    @OneToMany(mappedBy = "salesReturn", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<SalesReturnLine> lines = new ArrayList<>();

    /** Hóa đơn gốc và loại chứng từ, không đổi sau khi lập. */
    record Origin(SalesReturnKind kind, UUID invoiceId, UUID orgUnitId, UUID customerId) {}

    protected SalesReturn() {
        this.kind = SalesReturnKind.RETURN;
        this.invoiceId = new UUID(0, 0);
        this.customerId = new UUID(0, 0);
        this.reason = "";
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
    }

    SalesReturn(
            Origin origin,
            LocalDate docDate,
            @Nullable UUID warehouseId,
            String reason,
            List<SalesReturnLine.Content> lines) {
        super(origin.orgUnitId(), docDate, RetentionClass.R10);
        this.kind = origin.kind();
        this.invoiceId = origin.invoiceId();
        this.customerId = origin.customerId();
        this.warehouseId = warehouseId;
        this.reason = reason;
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(lines);
    }

    @Override
    public String documentType() {
        return SalesReturned.DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "TL";
    }

    @Override
    public String permissionBase() {
        return "sales.return";
    }

    @Override
    public String documentSummary() {
        return reason;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.CUSTOMER, customerId);
    }

    /** Giá trị chọn luồng duyệt: tổng giảm. */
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
        content.put("invoiceId", invoiceId);
        content.put("customerId", customerId);
        content.put("warehouseId", warehouseId);
        content.put("reason", reason);
        content.put("amount", amount);
        content.put("vatAmount", vatAmount);
        content.put("totalAmount", totalAmount);
        content.put("einvoiceSeries", einvoiceSeries);
        content.put("einvoiceNo", einvoiceNo);
        content.put("einvoiceDate", einvoiceDate);
        content.put(
                "lines",
                sortedLines().stream().map(SalesReturnLine::contentForHash).toList());
        // Chỉ thêm khóa khi có giá trị: mã băm của chứng từ ghi sổ trước ADR 0069 giữ nguyên.
        if (buyerName != null) {
            content.put("buyerName", buyerName);
            content.put("buyerTaxCode", buyerTaxCode);
            content.put("buyerAddress", buyerAddress);
        }
        return content;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    /** Số đã về kho của một dòng (đơn vị cơ sở); trống với giảm giá. Chỉ có trên chứng từ service trả ra. */
    @Nullable
    BigDecimal received(UUID lineId) {
        return received.get(lineId);
    }

    void showReceived(Map<UUID, BigDecimal> byLine) {
        this.received = Map.copyOf(byLine);
    }

    public @Nullable EInvoiceFailure getEinvoiceFailure() {
        return einvoiceFailure;
    }

    void showFailure(@Nullable EInvoiceFailure failure) {
        this.einvoiceFailure = failure;
    }

    public SalesReturnKind getKind() {
        return kind;
    }

    public UUID getInvoiceId() {
        return invoiceId;
    }

    public @Nullable UUID getWarehouseId() {
        return warehouseId;
    }

    public String getReason() {
        return reason;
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

    public List<SalesReturnLine> sortedLines() {
        List<SalesReturnLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(SalesReturnLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void changeHeader(LocalDate docDate, @Nullable UUID warehouseId, String reason) {
        requireDraft();
        changeDocDate(docDate);
        this.warehouseId = warehouseId;
        this.reason = reason;
    }

    /** Thay cả bộ dòng của bản nháp rồi tính lại tổng. */
    void replaceLines(List<SalesReturnLine.Content> newLines) {
        requireDraft();
        List<SalesReturnLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new SalesReturnLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.amount = Amounts.vnd(
                newLines.stream().map(SalesReturnLine.Content::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        this.vatAmount = Amounts.vnd(
                newLines.stream().map(SalesReturnLine.Content::vatAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        this.totalAmount = amount.add(vatAmount);
    }
}
