package vn.mep.sales.internal.order;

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
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.sales.internal.pricelist.SalesLinePricing;

/**
 * Đơn bán, ánh xạ {@code sal.sales_order}: chứng từ loại {@value #DOCUMENT_TYPE}, số {@code DBH-…} cấp khi duyệt, lưu
 * {@code R10}, tách nhiệm {@code FULL}, chọn luồng theo tổng sau thuế. Có {@link #getExceptionReason() lý do ngoại lệ} (đặt lúc
 * trình) thì chọn luồng của loại {@value #EXCEPTION_FLOW_TYPE} và bắt buộc có luồng cấu hình (D-9). Không bút toán; dừng ở
 * {@code APPROVED}, đóng phần còn lại bằng {@link #close}.
 */
@Entity
@Table(schema = "sal", name = "sales_order")
@AuditTrail
public class SalesOrder extends DocumentEntity {

    /** Loại chứng từ (khóa của bộ cấp số và luồng duyệt thường). */
    public static final String DOCUMENT_TYPE = "SALES_ORDER";

    /** Loại luồng duyệt của đơn vượt hạn mức công nợ hoặc chiết khấu (Trưởng phòng kinh doanh rồi Giám đốc). */
    public static final String EXCEPTION_FLOW_TYPE = "SALES_ORDER_EXCEPTION";

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "warehouse_id", nullable = false)
    private UUID warehouseId;

    @Column(name = "quotation_id", updatable = false)
    private @Nullable UUID quotationId;

    @Column(name = "opening_ref", updatable = false)
    private @Nullable String openingRef;

    @Column(name = "delivery_date")
    private @Nullable LocalDate deliveryDate;

    @Column(name = "description", nullable = false)
    private String description;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "exception_reason")
    private @Nullable ExceptionReason exceptionReason;

    @Column(name = "credit_limit", precision = 19, scale = 0)
    private @Nullable BigDecimal creditLimit;

    @Column(name = "credit_exposure", precision = 19, scale = 0)
    private @Nullable BigDecimal creditExposure;

    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    @Column(name = "closed_by")
    private @Nullable UUID closedBy;

    @Column(name = "close_reason")
    private @Nullable String closeReason;

    /** Đã giao tới đâu; service điền khi trả danh sách, không phải cột. */
    @Transient
    private DeliveryProgress deliveryProgress = DeliveryProgress.NONE;

    @OneToMany(mappedBy = "salesOrder", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<SalesOrderLine> lines = new ArrayList<>();

    /** Phần đầu của đơn khi lập hoặc sửa. */
    record Header(
            UUID orgUnitId,
            LocalDate docDate,
            UUID customerId,
            UUID warehouseId,
            @Nullable LocalDate deliveryDate,
            String description) {

        Header {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(description, "description");
        }
    }

    protected SalesOrder() {
        this.customerId = new UUID(0, 0);
        this.warehouseId = new UUID(0, 0);
        this.description = "";
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
    }

    SalesOrder(Header header, @Nullable UUID quotationId, List<SalesLinePricing.Computed> lines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.customerId = header.customerId();
        this.warehouseId = header.warehouseId();
        this.deliveryDate = header.deliveryDate();
        this.description = header.description();
        this.quotationId = quotationId;
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(lines);
    }

    /** Đơn đang dở đầu kỳ: phần còn lại của đơn số {@code openingRef} ở sổ cũ. */
    static SalesOrder opening(Header header, String openingRef, List<SalesLinePricing.Computed> lines) {
        SalesOrder order = new SalesOrder(header, null, lines);
        order.openingRef = openingRef;
        return order;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "DBH";
    }

    @Override
    public String permissionBase() {
        return "sales.order";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.CUSTOMER, customerId);
    }

    @Override
    public BigDecimal approvalAmount() {
        return totalAmount;
    }

    /** Đơn có lý do ngoại lệ đi luồng riêng; lý do đặt lúc trình nên ổn định suốt một lượt trình. */
    @Override
    public String approvalFlowType() {
        return exceptionReason == null ? DOCUMENT_TYPE : EXCEPTION_FLOW_TYPE;
    }

    @Override
    public List<String> exceptionFlowTypes() {
        return List.of(EXCEPTION_FLOW_TYPE);
    }

    /** Đơn ngoại lệ không được rơi về một cấp khi tenant thiếu luồng (D-9). */
    @Override
    public boolean requiresConfiguredFlow() {
        return exceptionReason != null;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("customerId", customerId);
        content.put("warehouseId", warehouseId);
        content.put("quotationId", quotationId);
        content.put("deliveryDate", deliveryDate);
        if (openingRef != null) {
            content.put("openingRef", openingRef);
        }
        content.put("description", description);
        content.put("amount", amount);
        content.put("vatAmount", vatAmount);
        content.put("totalAmount", totalAmount);
        content.put("exceptionReason", exceptionReason == null ? null : exceptionReason.name());
        content.put(
                "lines",
                sortedLines().stream().map(SalesOrderLine::contentForHash).toList());
        return content;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public @Nullable UUID getQuotationId() {
        return quotationId;
    }

    /** Số đơn ở sổ cũ khi là đơn đang dở đầu kỳ (mục 11.1), {@code null} với đơn lập trên hệ thống. */
    public @Nullable String getOpeningRef() {
        return openingRef;
    }

    public boolean isOpening() {
        return openingRef != null;
    }

    public @Nullable LocalDate getDeliveryDate() {
        return deliveryDate;
    }

    public String getDescription() {
        return description;
    }

    public DeliveryProgress getDeliveryProgress() {
        return deliveryProgress;
    }

    void showProgress(DeliveryProgress progress) {
        this.deliveryProgress = progress;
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

    public @Nullable ExceptionReason getExceptionReason() {
        return exceptionReason;
    }

    public @Nullable BigDecimal getCreditLimit() {
        return creditLimit;
    }

    public @Nullable BigDecimal getCreditExposure() {
        return creditExposure;
    }

    public @Nullable Instant getClosedAt() {
        return closedAt;
    }

    public @Nullable UUID getClosedBy() {
        return closedBy;
    }

    public @Nullable String getCloseReason() {
        return closeReason;
    }

    public boolean isClosed() {
        return closedAt != null;
    }

    public List<SalesOrderLine> sortedLines() {
        List<SalesOrderLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(SalesOrderLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void changeHeader(Header header) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.customerId = header.customerId();
        this.warehouseId = header.warehouseId();
        this.deliveryDate = header.deliveryDate();
        this.description = header.description();
    }

    /** Thay cả bộ dòng của bản nháp rồi tính lại tổng. */
    void replaceLines(List<SalesLinePricing.Computed> newLines) {
        requireDraft();
        List<SalesOrderLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new SalesOrderLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.amount = newLines.stream().map(SalesLinePricing.Computed::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.vatAmount =
                newLines.stream().map(SalesLinePricing.Computed::vatAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.totalAmount = amount.add(vatAmount);
    }

    /** Ghi kết quả kiểm lúc trình (đơn còn nháp): lý do ngoại lệ, hạn mức và mức dùng hạn mức (trống khi không kiểm). */
    void recordSubmitCheck(
            @Nullable ExceptionReason reason, @Nullable BigDecimal limit, @Nullable BigDecimal exposure) {
        requireDraft();
        this.exceptionReason = reason;
        this.creditLimit = limit == null ? null : Amounts.vnd(limit);
        this.creditExposure = exposure == null ? null : Amounts.vnd(exposure);
    }

    void close(Instant at, UUID by, String reason) {
        this.closedAt = at;
        this.closedBy = by;
        this.closeReason = reason;
    }
}
