package vn.mep.manufacturing.internal.order;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Lệnh sản xuất, ánh xạ {@code mfg.production_order}: chứng từ loại {@value #DOCUMENT_TYPE}, số {@code LSX-…} cấp khi duyệt, lưu
 * {@code R10}, tách nhiệm {@code FULL}. Duyệt là phát hành; lệnh dừng ở {@code APPROVED} và kết thúc bằng {@link #close}. Không có bút
 * toán của riêng lệnh: chi phí ghi qua phiếu kho lập từ lệnh.
 * <p>
 * Số đã nhập và số không đạt ghi bằng JDBC dưới khóa của lệnh ({@link OrderCounters}), nên khai {@code updatable = false}.
 */
@Entity
@Table(schema = "mfg", name = "production_order")
@AuditTrail
public class ProductionOrder extends DocumentEntity {

    /** Loại chứng từ (khóa của bộ cấp số, luồng duyệt và phần giữ hàng). */
    public static final String DOCUMENT_TYPE = "PRODUCTION_ORDER";

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "bom_id", nullable = false)
    private UUID bomId;

    @Column(name = "routing_id")
    private @Nullable UUID routingId;

    @Column(name = "material_warehouse_id", nullable = false)
    private UUID materialWarehouseId;

    @Column(name = "receipt_warehouse_id", nullable = false)
    private UUID receiptWarehouseId;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "description", nullable = false)
    private String description;

    /** Dòng đơn bán mà lệnh làm theo (MTO), chỉ để tham chiếu. */
    @Column(name = "sales_order_line_id")
    private @Nullable UUID salesOrderLineId;

    @Column(name = "received_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal receivedQuantity;

    @Column(name = "rejected_quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal rejectedQuantity;

    /** Số lệnh ở sổ cũ, chỉ có với lệnh đang làm nhập đầu kỳ. */
    @Column(name = "opening_ref", updatable = false, length = 50)
    private @Nullable String openingRef;

    @Column(name = "closed_on")
    private @Nullable LocalDate closedOn;

    @Column(name = "closed_by")
    private @Nullable UUID closedBy;

    @Column(name = "close_reason")
    private @Nullable String closeReason;

    @OneToMany(mappedBy = "productionOrder", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ProductionOrderMaterial> materials = new ArrayList<>();

    @OneToMany(mappedBy = "productionOrder", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ProductionOrderOperation> operations = new ArrayList<>();

    /** Phần đầu của lệnh khi lập hoặc sửa; {@code orgUnitId} là phân xưởng thực hiện. */
    record Header(
            UUID orgUnitId,
            LocalDate docDate,
            UUID itemId,
            BigDecimal quantity,
            UUID bomId,
            @Nullable UUID routingId,
            UUID materialWarehouseId,
            UUID receiptWarehouseId,
            LocalDate startDate,
            LocalDate dueDate,
            String description,
            @Nullable UUID salesOrderLineId) {}

    /** Dành cho JPA. */
    protected ProductionOrder() {
        this.itemId = new UUID(0, 0);
        this.quantity = BigDecimal.ZERO;
        this.bomId = new UUID(0, 0);
        this.materialWarehouseId = new UUID(0, 0);
        this.receiptWarehouseId = new UUID(0, 0);
        this.startDate = LocalDate.EPOCH;
        this.dueDate = LocalDate.EPOCH;
        this.description = "";
        this.receivedQuantity = BigDecimal.ZERO;
        this.rejectedQuantity = BigDecimal.ZERO;
    }

    ProductionOrder(
            Header header,
            List<ProductionOrderMaterial.Content> materials,
            List<ProductionOrderOperation.Content> operations) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.itemId = header.itemId();
        this.quantity = header.quantity();
        this.bomId = header.bomId();
        this.routingId = header.routingId();
        this.materialWarehouseId = header.materialWarehouseId();
        this.receiptWarehouseId = header.receiptWarehouseId();
        this.startDate = header.startDate();
        this.dueDate = header.dueDate();
        this.description = header.description();
        this.salesOrderLineId = header.salesOrderLineId();
        this.receivedQuantity = Amounts.quantity(BigDecimal.ZERO);
        this.rejectedQuantity = Amounts.quantity(BigDecimal.ZERO);
        replaceLines(materials, operations);
    }

    /** Lệnh đang làm đầu kỳ: phần chưa nhập kho của lệnh số {@code openingRef} ở sổ cũ. */
    static ProductionOrder opening(
            Header header,
            String openingRef,
            List<ProductionOrderMaterial.Content> materials,
            List<ProductionOrderOperation.Content> operations) {
        ProductionOrder order = new ProductionOrder(header, materials, operations);
        order.openingRef = openingRef;
        return order;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "LSX";
    }

    @Override
    public String permissionBase() {
        return "manufacturing.order";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.ITEM, itemId);
    }

    /** Lệnh không có giá trị tiền: luồng duyệt chọn theo loại chứng từ. */
    @Override
    public @Nullable BigDecimal approvalAmount() {
        return null;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("itemId", itemId);
        content.put("quantity", quantity);
        content.put("bomId", bomId);
        content.put("routingId", routingId);
        content.put("materialWarehouseId", materialWarehouseId);
        content.put("receiptWarehouseId", receiptWarehouseId);
        content.put("startDate", startDate);
        content.put("dueDate", dueDate);
        content.put("description", description);
        content.put("salesOrderLineId", salesOrderLineId);
        if (openingRef != null) {
            content.put("openingRef", openingRef);
        }
        content.put(
                "materials",
                sortedMaterials().stream()
                        .map(ProductionOrderMaterial::contentForHash)
                        .toList());
        content.put(
                "operations",
                sortedOperations().stream()
                        .map(ProductionOrderOperation::contentForHash)
                        .toList());
        return content;
    }

    void change(
            Header header,
            List<ProductionOrderMaterial.Content> newMaterials,
            List<ProductionOrderOperation.Content> newOperations) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.itemId = header.itemId();
        this.quantity = header.quantity();
        this.bomId = header.bomId();
        this.routingId = header.routingId();
        this.materialWarehouseId = header.materialWarehouseId();
        this.receiptWarehouseId = header.receiptWarehouseId();
        this.startDate = header.startDate();
        this.dueDate = header.dueDate();
        this.description = header.description();
        this.salesOrderLineId = header.salesOrderLineId();
        replaceLines(newMaterials, newOperations);
    }

    /** Thay cả hai bộ dòng theo vị trí: dòng thứ i giữ số dòng i + 1, phần thừa bị xóa. */
    private void replaceLines(
            List<ProductionOrderMaterial.Content> newMaterials, List<ProductionOrderOperation.Content> newOperations) {
        List<ProductionOrderMaterial> currentMaterials = sortedMaterials();
        for (int i = 0; i < newMaterials.size(); i++) {
            if (i < currentMaterials.size()) {
                currentMaterials.get(i).change(newMaterials.get(i));
            } else {
                materials.add(new ProductionOrderMaterial(this, i + 1, newMaterials.get(i)));
            }
        }
        for (int i = newMaterials.size(); i < currentMaterials.size(); i++) {
            materials.remove(currentMaterials.get(i));
        }
        List<ProductionOrderOperation> currentOperations = sortedOperations();
        for (int i = 0; i < newOperations.size(); i++) {
            if (i < currentOperations.size()) {
                currentOperations.get(i).change(newOperations.get(i));
            } else {
                operations.add(new ProductionOrderOperation(this, i + 1, newOperations.get(i)));
            }
        }
        for (int i = newOperations.size(); i < currentOperations.size(); i++) {
            operations.remove(currentOperations.get(i));
        }
    }

    void close(LocalDate on, UUID by, @Nullable String reason) {
        this.closedOn = on;
        this.closedBy = by;
        this.closeReason = reason;
    }

    public UUID getItemId() {
        return itemId;
    }

    /** Số lượng cần làm, đơn vị cơ sở. */
    public BigDecimal getQuantity() {
        return quantity;
    }

    public UUID getBomId() {
        return bomId;
    }

    public @Nullable UUID getRoutingId() {
        return routingId;
    }

    public UUID getMaterialWarehouseId() {
        return materialWarehouseId;
    }

    public UUID getReceiptWarehouseId() {
        return receiptWarehouseId;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public String getDescription() {
        return description;
    }

    public @Nullable UUID getSalesOrderLineId() {
        return salesOrderLineId;
    }

    public @Nullable String getOpeningRef() {
        return openingRef;
    }

    public boolean isOpening() {
        return openingRef != null;
    }

    public @Nullable LocalDate getClosedOn() {
        return closedOn;
    }

    public @Nullable UUID getClosedBy() {
        return closedBy;
    }

    public @Nullable String getCloseReason() {
        return closeReason;
    }

    public boolean isClosed() {
        return closedOn != null;
    }

    public List<ProductionOrderMaterial> sortedMaterials() {
        List<ProductionOrderMaterial> sorted = new ArrayList<>(materials);
        sorted.sort(Comparator.comparingInt(ProductionOrderMaterial::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    public List<ProductionOrderOperation> sortedOperations() {
        List<ProductionOrderOperation> sorted = new ArrayList<>(operations);
        sorted.sort(Comparator.comparingInt(ProductionOrderOperation::getOpNo));
        return Collections.unmodifiableList(sorted);
    }
}
