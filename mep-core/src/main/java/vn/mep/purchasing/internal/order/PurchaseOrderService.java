package vn.mep.purchasing.internal.order;

import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.TextSearch;
import vn.mep.purchasing.internal.ItemLines;
import vn.mep.purchasing.internal.PurchaseFilters;
import vn.mep.purchasing.internal.PurchasingErrorCode;
import vn.mep.purchasing.internal.requisition.Requisition;
import vn.mep.purchasing.internal.requisition.RequisitionLine;
import vn.mep.purchasing.internal.requisition.RequisitionRepository;

/**
 * Đơn mua (thiết kế GĐ 2 mục 5.1): lập, sửa, xóa nháp, lập từ đề nghị mua, trình ({@code purchasing.order:create}), duyệt và
 * trả về ({@code :approve}, luồng theo tổng sau thuế), đóng phần còn lại ({@code :cancel}), xem ({@code :read}).
 * <ul>
 *   <li>Nhà cung cấp đang dùng, kho nhận đang dùng và không phải kho hàng gửi bán, đơn vị đang dùng.</li>
 *   <li>Mỗi dòng: mặt hàng lưu kho đang dùng, đơn vị tính quy đổi được, số lượng, đơn giá trước thuế, chiết khấu (VND); thành
 *       tiền = số lượng × đơn giá − chiết khấu, không âm; thuế suất tra theo loại thuế GTGT của mặt hàng ở ngày đơn
 *       ({@code MasterDataApi.vatRate}) và chép vào dòng.</li>
 *   <li>Đơn dừng ở {@code APPROVED}, không sự kiện: hàng về qua phiếu nhập kho lập từ đơn ({@link PurchaseOrderStockSource}).</li>
 * </ul>
 */
@Service
public class PurchaseOrderService {

    public static final String TOPIC = "pur.purchase_order";

    static final String CREATE = "purchasing.order:create";
    private static final String READ = "purchasing.order:read";
    private static final String APPROVE = "purchasing.order:approve";
    private static final String CANCEL = "purchasing.order:cancel";

    private final PurchaseOrderRepository orders;
    private final RequisitionRepository requisitions;
    private final DocumentLifecycle lifecycle;
    private final PurchaseOrderPricing pricing;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final DataScopes scopes;
    private final PlatformApi platform;
    private final Clock clock;

    PurchaseOrderService(
            PurchaseOrderRepository orders,
            RequisitionRepository requisitions,
            DocumentLifecycle lifecycle,
            PurchaseOrderPricing pricing,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            DataScopes scopes,
            PlatformApi platform,
            Clock clock) {
        this.orders = orders;
        this.requisitions = requisitions;
        this.lifecycle = lifecycle;
        this.pricing = pricing;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.scopes = scopes;
        this.platform = platform;
        this.clock = clock;
    }

    /**
     * Điều kiện của danh sách; trống là không lọc.
     *
     * @param awaitingReceipt chỉ đơn đã duyệt, chưa đóng, còn dòng chưa nhận đủ
     */
    public record Filter(
            @Nullable String q,
            @Nullable DocumentStatus status,
            @Nullable UUID supplierId,
            @Nullable UUID orgUnitId,
            @Nullable UUID warehouseId,
            @Nullable UUID requisitionId,
            boolean awaitingReceipt) {}

    /** Một dòng đơn khi lập hoặc sửa; {@code expectedDate} là ngày nhận hàng dự kiến. */
    public record LineInput(
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal unitPrice,
            @Nullable BigDecimal discountAmount,
            @Nullable LocalDate expectedDate) {

        public LineInput {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(unitPrice, "unitPrice");
        }
    }

    /** Nội dung đơn khi lập hoặc sửa. */
    public record OrderContent(
            UUID orgUnitId,
            LocalDate docDate,
            UUID supplierId,
            UUID warehouseId,
            String description,
            List<LineInput> lines) {

        public OrderContent {
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(description, "description");
            lines = List.copyOf(lines);
        }
    }

    /** Lập đơn từ đề nghị mua: dòng chép từ đề nghị với đơn giá 0 và ngày cần làm ngày nhận dự kiến, người mua sửa giá rồi trình. */
    public record FromRequisitionInput(
            UUID requisitionId,
            UUID orgUnitId,
            LocalDate docDate,
            UUID supplierId,
            UUID warehouseId,
            @Nullable String description) {

        public FromRequisitionInput {
            Objects.requireNonNull(requisitionId, "requisitionId");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(warehouseId, "warehouseId");
        }
    }

    @PreAuthorize("hasAuthority('purchasing.order:read')")
    @Transactional(readOnly = true)
    public Page<PurchaseOrder> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        Specification<PurchaseOrder> inRange = PurchaseFilters.dated(from, to);
        Page<PurchaseOrder> page = orders.findAll(
                inRange.and(scopes.of(READ).in("orgUnitId"))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("supplierId", filter.supplierId()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(TextSearch.equal("warehouseId", filter.warehouseId()))
                        .and(TextSearch.equal("requisitionId", filter.requisitionId()))
                        .and(filter.awaitingReceipt() ? awaitingReceipt() : Specification.unrestricted())
                        .and(TextSearch.of(filter.q()).in("docNo", "description", "openingRef")),
                pageable);
        showProgress(page.getContent());
        return page;
    }

    /** Đơn đã duyệt, chưa đóng, còn dòng chưa nhận đủ. */
    private static Specification<PurchaseOrder> awaitingReceipt() {
        return (root, query, cb) -> {
            Subquery<Integer> line = Objects.requireNonNull(query).subquery(Integer.class);
            Root<PurchaseOrderLine> from = line.from(PurchaseOrderLine.class);
            line.select(cb.literal(1))
                    .where(
                            cb.equal(from.get("purchaseOrder"), root),
                            cb.lt(
                                    cb.sum(from.<BigDecimal>get("receivedQuantity"), from.get("rejectedQuantity")),
                                    from.<BigDecimal>get("baseQuantity")));
            return cb.and(
                    cb.equal(root.get("status"), DocumentStatus.APPROVED),
                    cb.isNull(root.get("closedAt")),
                    cb.exists(line));
        };
    }

    private void showProgress(List<PurchaseOrder> shown) {
        Map<UUID, PurchaseOrderRepository.Receiving> byOrder = new HashMap<>();
        orders.receiving(shown.stream().map(PurchaseOrder::requireId).toList())
                .forEach(row -> byOrder.put(row.getOrderId(), row));
        shown.forEach(order -> {
            PurchaseOrderRepository.Receiving row = byOrder.get(order.requireId());
            order.showProgress(
                    row == null || row.getHandled().signum() == 0
                            ? ReceiptProgress.NONE
                            : row.getOpenLines() == 0 ? ReceiptProgress.FULL : ReceiptProgress.PARTIAL);
        });
    }

    @PreAuthorize("hasAuthority('purchasing.order:read')")
    @Transactional(readOnly = true)
    public PurchaseOrder get(UUID id) {
        return loaded(readable(id));
    }

    /** @throws BusinessException {@code ORDER_INVALID}, {@code REFERENCE_INVALID} */
    @PreAuthorize("hasAuthority('purchasing.order:create')")
    @Transactional
    public PurchaseOrder create(OrderContent content) {
        requireScope(CREATE, content.orgUnitId());
        List<PurchaseOrderLine.Content> lines = checked(content);
        PurchaseOrder saved = orders.saveAndFlush(new PurchaseOrder(header(content), null, null, lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Lập đơn nháp cho phần chưa nhận của một đơn ở sổ cũ (mẫu nhập {@code OPENING_PURCHASE_ORDER}, thiết kế GĐ 2 mục 9).
     *
     * @throws BusinessException {@code ORDER_INVALID}, {@code REFERENCE_INVALID}
     */
    @PreAuthorize("hasAuthority('purchasing.order:create')")
    @Transactional
    public PurchaseOrder createOpening(OrderContent content, String openingRef) {
        requireScope(CREATE, content.orgUnitId());
        if (orders.existsByOpeningRef(openingRef)) {
            throw new BusinessException(
                    PurchasingErrorCode.ORDER_INVALID,
                    "Đơn mua không hợp lệ.",
                    List.of(new FieldViolation("openingRef", "Đơn " + openingRef + " của sổ cũ đã được nạp.")));
        }
        List<PurchaseOrderLine.Content> lines = checked(content);
        PurchaseOrder saved = orders.saveAndFlush(PurchaseOrder.opening(header(content), openingRef, lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Lập đơn nháp từ đề nghị mua đã duyệt; mỗi đề nghị chỉ một đơn.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code REQUISITION_USED}, {@code DOCUMENT_INVALID_STATE},
     *     {@code ORDER_INVALID}, {@code REFERENCE_INVALID}
     */
    @PreAuthorize("hasAuthority('purchasing.order:create')")
    @Transactional
    public PurchaseOrder createFromRequisition(FromRequisitionInput input) {
        requireScope(CREATE, input.orgUnitId());
        Requisition requisition = unusedRequisition(input.requisitionId());
        List<LineInput> lines = new ArrayList<>();
        for (RequisitionLine line : requisition.sortedLines()) {
            LocalDate needDate = line.getNeedDate();
            lines.add(new LineInput(
                    line.getItemId(),
                    line.getUomId(),
                    line.getQuantity(),
                    BigDecimal.ZERO,
                    null,
                    needDate == null || needDate.isBefore(input.docDate()) ? null : needDate));
        }
        String description = ItemLines.blankToNull(input.description());
        OrderContent content = new OrderContent(
                input.orgUnitId(),
                input.docDate(),
                input.supplierId(),
                input.warehouseId(),
                description == null ? requisition.getDescription() : description,
                lines);
        List<PurchaseOrderLine.Content> checkedLines = checked(content);
        PurchaseOrder saved =
                orders.saveAndFlush(new PurchaseOrder(header(content), requisition.requireId(), null, checkedLines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Lập đơn nháp theo báo giá được chọn; yêu cầu báo giá có đề nghị mua gốc thì đơn cũng là đơn của đề nghị đó.
     *
     * @throws BusinessException {@code REQUISITION_USED}, {@code DOCUMENT_INVALID_STATE}, {@code ORDER_INVALID}, {@code REFERENCE_INVALID}
     */
    @PreAuthorize("hasAuthority('purchasing.order:create')")
    @Transactional
    public PurchaseOrder createFromRfq(OrderContent content, UUID rfqId, @Nullable UUID requisitionId) {
        requireScope(CREATE, content.orgUnitId());
        if (requisitionId != null) {
            unusedRequisition(requisitionId);
        }
        List<PurchaseOrderLine.Content> lines = checked(content);
        PurchaseOrder saved = orders.saveAndFlush(new PurchaseOrder(header(content), requisitionId, rfqId, lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** Khóa đề nghị mua đã duyệt và chưa thành đơn mua nào. */
    private Requisition unusedRequisition(UUID requisitionId) {
        Requisition requisition = requisitions
                .findForUpdate(requisitionId)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy đề nghị mua " + requisitionId));
        scopes.requireWriteScope(CREATE, requisition.getOrgUnitId(), "đề nghị mua");
        if (requisition.getStatus() != DocumentStatus.APPROVED) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ đề nghị mua đã duyệt mới lập được đơn mua.");
        }
        if (orders.existsByRequisitionId(requisitionId)) {
            throw new BusinessException(
                    PurchasingErrorCode.REQUISITION_USED, "Đề nghị mua này đã được chuyển thành đơn mua.");
        }
        return requisition;
    }

    /** @throws BusinessException {@code ORDER_INVALID}, {@code REFERENCE_INVALID}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('purchasing.order:create')")
    @Transactional
    public PurchaseOrder update(UUID id, long expectedVersion, OrderContent content) {
        PurchaseOrder order = orders.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, order.getOrgUnitId());
        ETags.requireVersion(order, expectedVersion + 1);
        requireDraft(order);
        requireScope(CREATE, content.orgUnitId());
        List<PurchaseOrderLine.Content> lines = checked(content);
        order.changeHeader(header(content));
        order.replaceLines(lines);
        PurchaseOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.order:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        PurchaseOrder order = writable(id, CREATE);
        ETags.requireVersion(order, expectedVersion);
        requireDraft(order);
        orders.delete(order);
        orders.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** Trình: kiểm lại tham chiếu (nhà cung cấp, kho, mặt hàng còn dùng được). */
    @PreAuthorize("hasAuthority('purchasing.order:create')")
    @Transactional
    public PurchaseOrder submit(UUID id, @Nullable String comment) {
        PurchaseOrder order = loaded(writable(id, CREATE));
        requireUsable(order.getOrgUnitId(), order.getSupplierId(), order.getWarehouseId());
        lifecycle.submit(order, comment);
        PurchaseOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /** Duyệt một cấp (luồng theo tổng sau thuế); duyệt đủ cấp thì đơn được cấp số và mở để nhận hàng. */
    @PreAuthorize("hasAuthority('purchasing.order:approve')")
    @Transactional
    public PurchaseOrder approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        PurchaseOrder order = writable(id, APPROVE);
        ETags.requireVersion(order, expectedVersion);
        loaded(order);
        requireUsable(order.getOrgUnitId(), order.getSupplierId(), order.getWarehouseId());
        lifecycle.approve(order, comment, exceptionReason);
        PurchaseOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.order:approve')")
    @Transactional
    public PurchaseOrder returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        PurchaseOrder order = writable(id, APPROVE);
        ETags.requireVersion(order, expectedVersion);
        lifecycle.returnToDraft(order, comment);
        PurchaseOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Đóng đơn đã duyệt: phần chưa nhận không nhận nữa (D-15). Lý do 10–500 ký tự. Khóa đơn {@code FOR UPDATE} nên phiếu nhập
     * đang duyệt cùng lúc xếp hàng và thấy đơn đã đóng.
     *
     * @throws BusinessException {@code VALIDATION}, {@code CONFLICT}, {@code ORDER_NOT_OPEN}
     */
    @PreAuthorize("hasAuthority('purchasing.order:cancel')")
    @Transactional
    public PurchaseOrder close(UUID id, long expectedVersion, @Nullable String reason) {
        String stripped = reason == null ? "" : reason.strip();
        if (stripped.length() < 10 || stripped.length() > 500) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Lý do đóng đơn mua không hợp lệ.",
                    List.of(new FieldViolation("reason", "Lý do từ 10 đến 500 ký tự.")));
        }
        PurchaseOrder order = orders.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(CANCEL, order.getOrgUnitId());
        ETags.requireVersion(order, expectedVersion);
        if (order.getStatus() != DocumentStatus.APPROVED || order.isClosed()) {
            throw new BusinessException(
                    PurchasingErrorCode.ORDER_NOT_OPEN, "Chỉ đóng được đơn mua đã duyệt và chưa đóng.");
        }
        order.close(clock.instant(), CurrentUser.require().userId(), stripped);
        PurchaseOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    @PreAuthorize("hasAuthority('purchasing.order:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    private List<PurchaseOrderLine.Content> checked(OrderContent content) {
        List<FieldViolation> violations = new ArrayList<>();
        if (content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Đơn mua cần ít nhất một dòng."));
        }
        List<PurchaseOrderLine.Content> lines = pricing.compute(content.docDate(), content.lines(), violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(PurchasingErrorCode.ORDER_INVALID, "Đơn mua không hợp lệ.", violations);
        }
        requireUsable(content.orgUnitId(), content.supplierId(), content.warehouseId());
        return lines;
    }

    private void requireUsable(UUID orgUnitId, UUID supplierId, UUID warehouseId) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        if (!masterData.supplierUsable(supplierId)) {
            violations.add(
                    new FieldViolation("supplierId", "Nhà cung cấp chưa được duyệt, đã ngừng dùng hoặc không có."));
        }
        WarehouseInfo warehouse = masterData.warehouse(warehouseId).orElse(null);
        if (warehouse == null || !warehouse.active()) {
            violations.add(new FieldViolation("warehouseId", "Kho nhận đã ngừng dùng hoặc không có."));
        } else if (warehouse.type() == WarehouseType.CONSIGNMENT) {
            violations.add(new FieldViolation("warehouseId", "Không nhận hàng mua thẳng vào kho hàng gửi bán."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    PurchasingErrorCode.REFERENCE_INVALID, "Đơn mua có tham chiếu không dùng được.", violations);
        }
    }

    private static PurchaseOrder.Header header(OrderContent content) {
        return new PurchaseOrder.Header(
                content.orgUnitId(),
                content.docDate(),
                content.supplierId(),
                content.warehouseId(),
                content.description());
    }

    private static void requireDraft(PurchaseOrder order) {
        if (order.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được đơn mua còn nháp.");
        }
    }

    /** Để xem: ngoài phạm vi của quyền xem thì như không có (ADR 0074). */
    private PurchaseOrder readable(UUID id) {
        return orders.findById(id)
                .filter(order -> scopes.of(READ).contains(order.getOrgUnitId()))
                .orElseThrow(() -> notFound(id));
    }

    /** Để ghi: ngoài phạm vi của {@code permission} thì 403. */
    private PurchaseOrder writable(UUID id, String permission) {
        PurchaseOrder order = orders.findById(id).orElseThrow(() -> notFound(id));
        requireScope(permission, order.getOrgUnitId());
        return order;
    }

    private void requireScope(String permission, UUID orgUnitId) {
        scopes.requireWriteScope(permission, orgUnitId, "đơn mua");
    }

    private PurchaseOrder loaded(PurchaseOrder order) {
        order.sortedLines();
        showProgress(List.of(order));
        return order;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy đơn mua " + id);
    }
}
