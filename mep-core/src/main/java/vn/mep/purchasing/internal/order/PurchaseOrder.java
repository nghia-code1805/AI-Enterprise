package vn.mep.purchasing.internal.order;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Đơn mua, ánh xạ {@code pur.purchase_order}: chứng từ loại {@value #DOCUMENT_TYPE}, số {@code DMH-…} cấp khi duyệt, lưu
 * {@code R10}, tách nhiệm {@code FULL}, chọn luồng duyệt theo tổng sau thuế (M-3). Đơn dừng ở {@code APPROVED}: không bút toán;
 * số đã nhận và số không đạt của dòng do nguồn phiếu nhập kho cộng (JDBC, không qua thực thể này); phần còn lại đóng bằng
 * {@link #close}.
 */
@Entity
@Table(schema = "pur", name = "purchase_order")
@AuditTrail
public class PurchaseOrder extends DocumentEntity {

    /** Loại chứng từ (khóa của bộ cấp số, luồng duyệt và nguồn phiếu kho). */
    public static final String DOCUMENT_TYPE = "PURCHASE_ORDER";

    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Column(name = "warehouse_id", nullable = false)
    private UUID warehouseId;

    @Column(name = "requisition_id", updatable = false)
    private @Nullable UUID requisitionId;

    @Column(name = "rfq_id", updatable = false)
    private @Nullable UUID rfqId;

    @Column(name = "opening_ref", updatable = false)
    private @Nullable String openingRef;

    @Column(name = "description", nullable = false)
    private String description;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "vat_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal vatAmount;

    @Column(name = "total_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal totalAmount;

    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    @Column(name = "closed_by")
    private @Nullable UUID closedBy;

    @Column(name = "close_reason")
    private @Nullable String closeReason;

    @OneToMany(mappedBy = "purchaseOrder", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<PurchaseOrderLine> lines = new ArrayList<>();

    @Transient
    private ReceiptProgress receiptProgress = ReceiptProgress.NONE;

    /** Phần đầu của đơn khi lập hoặc sửa. */
    record Header(UUID orgUnitId, LocalDate docDate, UUID supplierId, UUID warehouseId, String description) {

        Header {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(description, "description");
        }
    }

    protected PurchaseOrder() {
        this.supplierId = new UUID(0, 0);
        this.warehouseId = new UUID(0, 0);
        this.description = "";
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
    }

    PurchaseOrder(
            Header header, @Nullable UUID requisitionId, @Nullable UUID rfqId, List<PurchaseOrderLine.Content> lines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.supplierId = header.supplierId();
        this.warehouseId = header.warehouseId();
        this.description = header.description();
        this.requisitionId = requisitionId;
        this.rfqId = rfqId;
        this.amount = BigDecimal.ZERO;
        this.vatAmount = BigDecimal.ZERO;
        this.totalAmount = BigDecimal.ZERO;
        replaceLines(lines);
    }

    /** Đơn đang dở đầu kỳ: phần chưa nhận của đơn số {@code openingRef} ở sổ cũ. */
    static PurchaseOrder opening(Header header, String openingRef, List<PurchaseOrderLine.Content> lines) {
        PurchaseOrder order = new PurchaseOrder(header, null, null, lines);
        order.openingRef = openingRef;
        return order;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "DMH";
    }

    @Override
    public String permissionBase() {
        return "purchasing.order";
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

    /** Giá trị chọn luồng duyệt theo hạn mức: tổng sau thuế (M-3). */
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
        content.put("supplierId", supplierId);
        content.put("warehouseId", warehouseId);
        content.put("requisitionId", requisitionId);
        if (rfqId != null) {
            content.put("rfqId", rfqId);
        }
        if (openingRef != null) {
            content.put("openingRef", openingRef);
        }
        content.put("description", description);
        content.put("amount", amount);
        content.put("vatAmount", vatAmount);
        content.put("totalAmount", totalAmount);
        content.put(
                "lines",
                sortedLines().stream().map(PurchaseOrderLine::contentForHash).toList());
        return content;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public @Nullable UUID getRequisitionId() {
        return requisitionId;
    }

    public @Nullable UUID getRfqId() {
        return rfqId;
    }

    /** Số đơn ở sổ cũ khi là đơn đang dở đầu kỳ (mục 11.1), {@code null} với đơn lập trên hệ thống. */
    public @Nullable String getOpeningRef() {
        return openingRef;
    }

    public boolean isOpening() {
        return openingRef != null;
    }

    /** Đã nhận hàng tới đâu; service điền khi trả ra ngoài, không phải cột. */
    public ReceiptProgress getReceiptProgress() {
        return receiptProgress;
    }

    void showProgress(ReceiptProgress progress) {
        this.receiptProgress = progress;
    }

    public String getDescription() {
        return description;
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

    public List<PurchaseOrderLine> sortedLines() {
        List<PurchaseOrderLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(PurchaseOrderLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    void changeHeader(Header header) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.supplierId = header.supplierId();
        this.warehouseId = header.warehouseId();
        this.description = header.description();
    }

    /** Đóng đơn đã duyệt: không nhận thêm hàng (D-15). Người gọi kiểm trạng thái. */
    void close(Instant at, UUID by, String reason) {
        this.closedAt = at;
        this.closedBy = by;
        this.closeReason = reason;
    }

    /** Thay cả bộ dòng của bản nháp rồi tính lại tổng. */
    void replaceLines(List<PurchaseOrderLine.Content> newLines) {
        requireDraft();
        List<PurchaseOrderLine> current = new ArrayList<>(sortedLines());
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new PurchaseOrderLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
        this.amount = newLines.stream().map(PurchaseOrderLine.Content::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.vatAmount =
                newLines.stream().map(PurchaseOrderLine.Content::vatAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.totalAmount = amount.add(vatAmount);
    }
}
