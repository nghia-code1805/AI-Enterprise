package vn.mep.manufacturing.internal.order;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.InventoryApi;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.manufacturing.internal.ProducedItems;
import vn.mep.manufacturing.internal.bom.Bom;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.manufacturing.internal.bom.BomService;
import vn.mep.manufacturing.internal.routing.Routing;
import vn.mep.manufacturing.internal.routing.RoutingService;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.StockDateGuard;
import vn.mep.platform.kernel.TextSearch;
import vn.mep.sales.SalesApi;

/**
 * Lệnh sản xuất (thiết kế GĐ 3 mục 5.2): lập, sửa, xóa nháp, trình ({@code manufacturing.order:create}), duyệt và trả về
 * ({@code :approve}), đóng ({@code :cancel}), xem ({@code :read}). Thao tác ghi kiểm phạm vi đơn vị theo phân xưởng của lệnh.
 * <ul>
 *   <li><b>Lập và sửa:</b> công đoạn luôn chép từ quy trình hiệu lực ở ngày bắt đầu; dòng định mức chép từ BOM hiệu lực, trừ khi người
 *       lập gửi bộ dòng riêng (TK-2). Không có BOM hiệu lực thì {@code BOM_NOT_FOUND}.</li>
 *   <li><b>Lệnh đang làm đầu kỳ</b> ({@link #createOpening}): chỉ phần còn lại, bản nháp không sửa được; giá tạm tính khi nhập kho phải là
 *       giá kế hoạch vì định mức của lệnh chỉ còn một phần.</li>
 *   <li><b>Duyệt cấp cuối:</b> giữ nguyên vật liệu, có bao nhiêu giữ bấy nhiêu; phản hồi kèm mặt hàng thiếu.</li>
 *   <li><b>Đóng:</b> không còn phiếu kho hay phiếu báo công đoạn chưa ghi sổ; nhả giữ hàng. Không mở lại (TK-3).</li>
 * </ul>
 */
@Service
public class ProductionOrderService {

    static final String TOPIC = "mfg.production_order";

    private final ProductionOrderRepository orders;
    private final BomService boms;
    private final RoutingService routings;
    private final DocumentLifecycle lifecycle;
    private final OrderCounters counters;
    private final InventoryApi inventory;
    private final MasterDataApi masterData;
    private final SalesApi sales;
    private final PlatformApi platform;
    private final StockDateGuard dates;

    ProductionOrderService(
            ProductionOrderRepository orders,
            BomService boms,
            RoutingService routings,
            DocumentLifecycle lifecycle,
            OrderCounters counters,
            InventoryApi inventory,
            MasterDataApi masterData,
            SalesApi sales,
            PlatformApi platform,
            StockDateGuard dates) {
        this.orders = orders;
        this.boms = boms;
        this.routings = routings;
        this.lifecycle = lifecycle;
        this.counters = counters;
        this.inventory = inventory;
        this.masterData = masterData;
        this.sales = sales;
        this.platform = platform;
        this.dates = dates;
    }

    /** Một dòng định mức do người lập sửa; số lượng cho cả lệnh theo đơn vị cơ sở. */
    public record MaterialInput(
            BomLineKind kind,
            UUID itemId,
            BigDecimal requiredQuantity,
            @Nullable BigDecimal estimatedUnitValue) {}

    /**
     * Nội dung lệnh khi lập hoặc sửa; {@code materials} trống ({@code null}) là chép từ BOM; {@code salesOrderLineId} là dòng đơn bán mà
     * lệnh làm theo (MTO), chỉ để tham chiếu.
     */
    public record OrderContent(
            UUID orgUnitId,
            LocalDate docDate,
            UUID itemId,
            BigDecimal quantity,
            UUID materialWarehouseId,
            UUID receiptWarehouseId,
            LocalDate startDate,
            LocalDate dueDate,
            String description,
            @Nullable List<MaterialInput> materials,
            @Nullable UUID salesOrderLineId) {}

    /** Một dòng định mức chưa giữ đủ hàng (đơn vị cơ sở). */
    public record Shortage(UUID materialLineId, UUID itemId, BigDecimal required, BigDecimal reserved) {}

    /** Kết quả duyệt: lệnh và các dòng thiếu nguyên vật liệu (chỉ có khi duyệt đủ cấp). */
    public record Approved(ProductionOrder order, List<Shortage> shortages) {}

    /** Số đã xuất và đã trả của một dòng định mức (dòng phế liệu: đã trả là đã thu hồi). */
    public record MaterialProgress(BigDecimal issued, BigDecimal returned) {}

    /** Số đạt và số hỏng đã báo của một công đoạn. */
    public record OperationProgress(BigDecimal good, BigDecimal rejected) {}

    /** Số theo dõi của lệnh, đọc mới. */
    public record Progress(
            BigDecimal received,
            BigDecimal rejected,
            Map<UUID, MaterialProgress> materials,
            Map<UUID, OperationProgress> operations) {}

    @PreAuthorize("hasAuthority('manufacturing.order:read')")
    @Transactional(readOnly = true)
    public Page<ProductionOrder> page(
            LocalDate from, LocalDate to, @Nullable String q, @Nullable DocumentStatus status, Pageable pageable) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
        Specification<ProductionOrder> inRange = (root, query, cb) -> cb.between(root.get("docDate"), from, to);
        return orders.findAll(
                inRange.and(TextSearch.equal("status", status))
                        .and(TextSearch.of(q).in("docNo", "openingRef", "description")),
                pageable);
    }

    @PreAuthorize("hasAuthority('manufacturing.order:read')")
    @Transactional(readOnly = true)
    public ProductionOrder get(UUID id) {
        return loaded(find(id));
    }

    /**
     * Số theo dõi của lệnh, đọc bằng JDBC vì thực thể có thể giữ số cũ. Ai xem hoặc thao tác được trên lệnh thì đọc được, để phản hồi
     * của trình, duyệt, đóng mang số đúng.
     */
    @PreAuthorize("hasAnyAuthority('manufacturing.order:read', 'manufacturing.order:create',"
            + " 'manufacturing.order:approve', 'manufacturing.order:cancel')")
    @Transactional(readOnly = true)
    public Progress progress(UUID id) {
        OrderCounters.OrderRow order = counters.order(id);
        Map<UUID, MaterialProgress> materials = new LinkedHashMap<>();
        for (OrderCounters.MaterialRow line : counters.materials(id)) {
            materials.put(line.id(), new MaterialProgress(line.issuedQuantity(), line.returnedQuantity()));
        }
        Map<UUID, OperationProgress> operations = new LinkedHashMap<>();
        for (OrderCounters.OperationRow operation : counters.operations(id)) {
            operations.put(
                    operation.id(), new OperationProgress(operation.goodQuantity(), operation.rejectedQuantity()));
        }
        return new Progress(order.receivedQuantity(), order.rejectedQuantity(), materials, operations);
    }

    /** @throws BusinessException {@code ORDER_INVALID}, {@code BOM_NOT_FOUND}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('manufacturing.order:create')")
    @Transactional
    public ProductionOrder create(OrderContent content) {
        requireScope("manufacturing.order:create", content.orgUnitId());
        Resolved resolved = resolve(content, false);
        return saved(new ProductionOrder(resolved.header(), resolved.materials(), resolved.operations()));
    }

    /**
     * Lập lệnh nháp cho phần chưa nhập kho của một lệnh ở sổ cũ (mẫu nhập {@code OPENING_PRODUCTION_ORDER}, thiết kế GĐ 3 mục 10).
     * {@code content.materials()} là vật tư còn phải xuất, có thể rỗng khi đã xuất hết; phế liệu dự kiến chép từ BOM.
     *
     * @throws BusinessException {@code ORDER_INVALID}, {@code BOM_NOT_FOUND}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('manufacturing.order:create')")
    @Transactional
    public ProductionOrder createOpening(OrderContent content, String openingRef) {
        requireScope("manufacturing.order:create", content.orgUnitId());
        if (orders.existsByOpeningRef(openingRef)) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_INVALID,
                    "Lệnh sản xuất không hợp lệ.",
                    List.of(new FieldViolation("openingRef", "Lệnh " + openingRef + " của sổ cũ đã được nạp.")));
        }
        Resolved resolved = resolve(content, true);
        return saved(
                ProductionOrder.opening(resolved.header(), openingRef, resolved.materials(), resolved.operations()));
    }

    /** @throws BusinessException {@code ORDER_INVALID}, {@code BOM_NOT_FOUND}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('manufacturing.order:create')")
    @Transactional
    public ProductionOrder update(UUID id, long expectedVersion, OrderContent content) {
        ProductionOrder order = orders.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(order, expectedVersion + 1);
        requireDraft(order);
        if (order.isOpening()) {
            // Sửa qua API dễ chép lại cả định mức của BOM, trong khi lệnh đầu kỳ chỉ còn một phần vật tư phải xuất.
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_INVALID,
                    "Lệnh đang làm đầu kỳ không sửa được: xóa bản nháp rồi nhập lại từ tệp.");
        }
        requireScope("manufacturing.order:create", order.getOrgUnitId());
        requireScope("manufacturing.order:create", content.orgUnitId());
        Resolved resolved = resolve(content, false);
        order.change(resolved.header(), resolved.materials(), resolved.operations());
        return saved(order);
    }

    @PreAuthorize("hasAuthority('manufacturing.order:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        ProductionOrder order = find(id);
        ETags.requireVersion(order, expectedVersion);
        requireDraft(order);
        requireScope("manufacturing.order:create", order.getOrgUnitId());
        orders.delete(order);
        orders.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** @throws BusinessException {@code ORDER_INVALID}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('manufacturing.order:create')")
    @Transactional
    public ProductionOrder submit(UUID id, @Nullable String comment) {
        ProductionOrder order = loaded(find(id));
        requireScope("manufacturing.order:create", order.getOrgUnitId());
        requireUsable(order);
        lifecycle.submit(order, comment);
        return saved(order);
    }

    /**
     * Duyệt một cấp. Cấp cuối phát hành lệnh và giữ nguyên vật liệu ở kho vật tư của lệnh.
     *
     * @throws BusinessException {@code ORDER_INVALID}, lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('manufacturing.order:approve')")
    @Transactional
    public Approved approve(UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        ProductionOrder order = loaded(find(id));
        ETags.requireVersion(order, expectedVersion);
        requireScope("manufacturing.order:approve", order.getOrgUnitId());
        requireUsable(order);
        List<Shortage> shortages = lifecycle.approve(order, comment, exceptionReason) == DocumentStatus.APPROVED
                ? reserve(order)
                : List.of();
        return new Approved(saved(order), shortages);
    }

    @PreAuthorize("hasAuthority('manufacturing.order:approve')")
    @Transactional
    public ProductionOrder returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        ProductionOrder order = find(id);
        ETags.requireVersion(order, expectedVersion);
        requireScope("manufacturing.order:approve", order.getOrgUnitId());
        lifecycle.returnToDraft(order, comment);
        return saved(order);
    }

    /**
     * Đóng lệnh đã duyệt: nhả phần giữ hàng còn lại, không nhận phiếu kho hay phiếu báo nào nữa, kể cả phiếu đảo. Khóa lệnh {@code FOR UPDATE} nên phiếu
     * kho đang duyệt cùng lúc xếp hàng và thấy lệnh đã đóng. Lý do (10–500 ký tự) bắt buộc khi nhập chưa đủ số của lệnh.
     *
     * @throws BusinessException {@code VALIDATION}, {@code CONFLICT}, {@code ORDER_NOT_OPEN}, {@code ORDER_HAS_OPEN_MOVES},
     *     {@code ORDER_HAS_OPEN_REPORTS}
     */
    @PreAuthorize("hasAuthority('manufacturing.order:cancel')")
    @Transactional
    public ProductionOrder close(UUID id, long expectedVersion, LocalDate closedOn, @Nullable String reason) {
        ProductionOrder order = orders.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(order, expectedVersion);
        requireScope("manufacturing.order:cancel", order.getOrgUnitId());
        if (order.getStatus() != DocumentStatus.APPROVED || order.isClosed()) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_NOT_OPEN, "Chỉ đóng được lệnh sản xuất đã duyệt và chưa đóng.");
        }
        String stripped = reason == null || reason.isBlank() ? null : reason.strip();
        requireCloseable(order, closedOn, stripped);
        dates.requireOpen(closedOn);
        if (inventory.hasUnpostedMoves(ProductionOrder.DOCUMENT_TYPE, id)) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_HAS_OPEN_MOVES,
                    "Lệnh còn phiếu kho chưa ghi sổ: duyệt hoặc xóa các phiếu đó trước khi đóng.");
        }
        if (counters.hasUnpostedReports(id)) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_HAS_OPEN_REPORTS,
                    "Lệnh còn phiếu báo công đoạn chưa ghi sổ: duyệt hoặc xóa các phiếu đó trước khi đóng.");
        }
        if (counters.hasPendingStationWork(id)) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_HAS_OPEN_REPORTS,
                    "Lệnh còn việc ở trạm chưa vào phiếu báo đã duyệt: gom và duyệt phiếu, hoặc loại dòng việc sai trước khi đóng.");
        }
        inventory.releaseReservation(ProductionOrder.DOCUMENT_TYPE, id);
        order.close(closedOn, CurrentUser.require().userId(), stripped);
        return saved(order);
    }

    @PreAuthorize("hasAuthority('manufacturing.order:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    private void requireCloseable(ProductionOrder order, LocalDate closedOn, @Nullable String reason) {
        List<FieldViolation> violations = new ArrayList<>();
        LocalDate earliest = counters.lastActivityOn(order.requireId())
                .filter(last -> last.isAfter(order.getDocDate()))
                .orElse(order.getDocDate());
        if (closedOn.isBefore(earliest)) {
            violations.add(new FieldViolation(
                    "closedOn",
                    "Ngày đóng không trước ngày lệnh và ngày phiếu kho, phiếu báo cuối cùng (" + earliest + ")."));
        }
        BigDecimal received = counters.order(order.requireId()).receivedQuantity();
        if (reason == null && received.compareTo(order.getQuantity()) < 0) {
            violations.add(new FieldViolation("reason", "Lệnh nhập chưa đủ số lượng: cần lý do đóng."));
        } else if (reason != null && (reason.length() < 10 || reason.length() > 500)) {
            violations.add(new FieldViolation("reason", "Lý do từ 10 đến 500 ký tự."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Chưa đóng được lệnh sản xuất.", violations);
        }
    }

    private List<Shortage> reserve(ProductionOrder order) {
        Map<UUID, ProductionOrderMaterial> byId = new LinkedHashMap<>();
        List<InventoryApi.ReserveLine> lines = new ArrayList<>();
        for (ProductionOrderMaterial line : order.sortedMaterials()) {
            if (line.getKind() == BomLineKind.MATERIAL) {
                byId.put(line.requireId(), line);
                lines.add(new InventoryApi.ReserveLine(
                        line.requireId(),
                        line.getItemId(),
                        order.getMaterialWarehouseId(),
                        line.getRequiredQuantity()));
            }
        }
        List<Shortage> shortages = new ArrayList<>();
        for (InventoryApi.Reserved reserved :
                inventory.reserve(ProductionOrder.DOCUMENT_TYPE, order.requireId(), lines)) {
            ProductionOrderMaterial line = Objects.requireNonNull(byId.get(reserved.sourceLineId()), "line");
            if (reserved.quantity().compareTo(line.getRequiredQuantity()) < 0) {
                shortages.add(new Shortage(
                        line.requireId(), line.getItemId(), line.getRequiredQuantity(), reserved.quantity()));
            }
        }
        return List.copyOf(shortages);
    }

    private record Resolved(
            ProductionOrder.Header header,
            List<ProductionOrderMaterial.Content> materials,
            List<ProductionOrderOperation.Content> operations) {}

    /**
     * Kiểm nội dung, tra BOM và quy trình hiệu lực ở ngày bắt đầu rồi dựng dòng định mức và công đoạn. {@code opening}: lệnh đầu kỳ,
     * bộ dòng của người lập chỉ có vật tư còn phải xuất.
     */
    private Resolved resolve(OrderContent content, boolean opening) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!positive(content.quantity())) {
            violations.add(new FieldViolation("quantity", "Số lượng lớn hơn 0, tối đa bốn chữ số lẻ."));
        }
        if (content.dueDate().isBefore(content.startDate())) {
            violations.add(new FieldViolation("dueDate", "Ngày hoàn thành không trước ngày bắt đầu."));
        }
        checkReferences(
                content.orgUnitId(),
                content.itemId(),
                content.materialWarehouseId(),
                content.receiptWarehouseId(),
                violations);
        checkSalesOrderLine(content, violations);
        throwIfAny(violations);
        Bom bom = boms.findEffective(content.itemId(), content.startDate())
                .orElseThrow(() -> new BusinessException(
                        ManufacturingErrorCode.BOM_NOT_FOUND,
                        "Mặt hàng chưa có BOM hiệu lực ở ngày bắt đầu " + content.startDate() + "."));
        List<MaterialInput> norm = bom.sortedLines().stream()
                .map(line -> new MaterialInput(
                        line.getKind(),
                        line.getItemId(),
                        line.requiredFor(content.quantity()),
                        line.getEstimatedUnitValue()))
                .toList();
        List<MaterialInput> inputs = new ArrayList<>(content.materials() == null ? norm : content.materials());
        if (opening) {
            norm.stream().filter(line -> line.kind() == BomLineKind.SCRAP).forEach(inputs::add);
        } else if (inputs.stream().noneMatch(line -> line.kind() == BomLineKind.MATERIAL)) {
            violations.add(new FieldViolation("materials", "Lệnh cần ít nhất một dòng vật tư."));
        }
        List<ProductionOrderMaterial.Content> materials = checkMaterials(content.itemId(), inputs, violations);
        throwIfAny(violations);
        Routing routing =
                routings.findEffective(content.itemId(), content.startDate()).orElse(null);
        List<ProductionOrderOperation.Content> operations = routing == null
                ? List.of()
                : routing.sortedOperations().stream()
                        .map(op -> new ProductionOrderOperation.Content(
                                op.getName(),
                                op.getWorkCenterId(),
                                op.getMachineHours(),
                                op.getLaborHours(),
                                op.getPieceRate()))
                        .toList();
        return new Resolved(
                new ProductionOrder.Header(
                        content.orgUnitId(),
                        content.docDate(),
                        content.itemId(),
                        Amounts.quantity(content.quantity()),
                        bom.requireId(),
                        routing == null ? null : routing.requireId(),
                        content.materialWarehouseId(),
                        content.receiptWarehouseId(),
                        content.startDate(),
                        content.dueDate(),
                        content.description(),
                        content.salesOrderLineId()),
                materials,
                operations);
    }

    private List<ProductionOrderMaterial.Content> checkMaterials(
            UUID productId, List<MaterialInput> inputs, List<FieldViolation> violations) {
        Set<String> seen = new HashSet<>();
        List<ProductionOrderMaterial.Content> lines = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            MaterialInput line = inputs.get(i);
            String path = "materials[" + i + "].";
            String itemProblem = materialProblem(
                    productId, line.itemId(), masterData.item(line.itemId()).orElse(null));
            if (itemProblem != null) {
                violations.add(new FieldViolation(path + "itemId", itemProblem));
            } else if (!seen.add(line.kind() + "/" + line.itemId())) {
                violations.add(new FieldViolation(path + "itemId", "Mặt hàng này đã có ở dòng khác cùng loại."));
            }
            if (!positive(line.requiredQuantity())) {
                violations.add(
                        new FieldViolation(path + "requiredQuantity", "Định mức lớn hơn 0, tối đa bốn chữ số lẻ."));
            }
            BigDecimal value = line.estimatedUnitValue();
            boolean scrap = line.kind() == BomLineKind.SCRAP;
            if (scrap ? value == null || !positive(value) : value != null) {
                violations.add(new FieldViolation(
                        path + "estimatedUnitValue",
                        scrap
                                ? "Dòng phế liệu cần giá ước tính lớn hơn 0, tối đa bốn chữ số lẻ."
                                : "Chỉ dòng phế liệu có giá ước tính."));
            }
            lines.add(new ProductionOrderMaterial.Content(
                    line.kind(),
                    line.itemId(),
                    Amounts.quantity(line.requiredQuantity()),
                    value == null ? null : Amounts.unitPrice(value)));
        }
        return lines;
    }

    static @Nullable String materialProblem(UUID productId, UUID itemId, @Nullable ItemInfo item) {
        if (item == null) {
            return "Không có mặt hàng này.";
        }
        if (itemId.equals(productId)) {
            return "Mặt hàng làm ra không là dòng của chính nó.";
        }
        if (!item.active()) {
            return "Mặt hàng " + item.code() + " đã ngừng dùng.";
        }
        return item.stocked() ? null : "Dịch vụ " + item.code() + " không lưu kho.";
    }

    private void requireUsable(ProductionOrder order) {
        List<FieldViolation> violations = new ArrayList<>();
        checkReferences(
                order.getOrgUnitId(),
                order.getItemId(),
                order.getMaterialWarehouseId(),
                order.getReceiptWarehouseId(),
                violations);
        throwIfAny(violations);
    }

    private void checkReferences(
            UUID orgUnitId,
            UUID itemId,
            UUID materialWarehouseId,
            UUID receiptWarehouseId,
            List<FieldViolation> violations) {
        if (!masterData.workshopUsable(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị phải là phân xưởng đang dùng."));
        }
        ProducedItems.check(masterData, itemId, violations);
        checkWarehouse("materialWarehouseId", materialWarehouseId, violations);
        checkWarehouse("receiptWarehouseId", receiptWarehouseId, violations);
    }

    private void checkSalesOrderLine(OrderContent content, List<FieldViolation> violations) {
        UUID lineId = content.salesOrderLineId();
        if (lineId == null) {
            return;
        }
        SalesApi.SalesOrderLineInfo line = sales.orderLine(lineId).orElse(null);
        if (line == null || !line.open()) {
            violations.add(
                    new FieldViolation("salesOrderLineId", "Dòng đơn bán không có, chưa duyệt hoặc đơn đã đóng."));
        } else if (!line.itemId().equals(content.itemId())) {
            violations.add(new FieldViolation("salesOrderLineId", "Dòng đơn bán là của mặt hàng khác."));
        }
    }

    private void checkWarehouse(String field, UUID warehouseId, List<FieldViolation> violations) {
        WarehouseInfo warehouse = masterData.warehouse(warehouseId).orElse(null);
        if (warehouse == null || !warehouse.active()) {
            violations.add(new FieldViolation(field, "Kho đã ngừng dùng hoặc không có."));
        } else if (warehouse.type() == WarehouseType.CONSIGNMENT) {
            violations.add(new FieldViolation(field, "Không dùng kho hàng gửi bán cho lệnh sản xuất."));
        }
    }

    private static void throwIfAny(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ManufacturingErrorCode.ORDER_INVALID, "Lệnh sản xuất không hợp lệ.", violations);
        }
    }

    private void requireScope(String permission, UUID orgUnitId) {
        masterData.requireWriteScope(permission, orgUnitId, "lệnh sản xuất của phân xưởng này");
    }

    private static void requireDraft(ProductionOrder order) {
        if (order.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được lệnh sản xuất còn nháp.");
        }
    }

    private static boolean positive(BigDecimal value) {
        return value.signum() > 0 && value.stripTrailingZeros().scale() <= Amounts.QUANTITY_SCALE;
    }

    private ProductionOrder saved(ProductionOrder order) {
        ProductionOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    private ProductionOrder find(UUID id) {
        return orders.findById(id).orElseThrow(() -> notFound(id));
    }

    private static ProductionOrder loaded(ProductionOrder order) {
        order.sortedMaterials();
        order.sortedOperations();
        return order;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lệnh sản xuất " + id);
    }
}
