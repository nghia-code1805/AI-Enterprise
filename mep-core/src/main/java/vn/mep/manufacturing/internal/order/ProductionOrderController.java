package vn.mep.manufacturing.internal.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Lệnh sản xuất ({@code /api/production-orders}); quyền kiểm ở {@link ProductionOrderService}. Phiếu kho của lệnh lập ở
 * {@code POST /api/stock-moves/from-source} với {@code sourceDocType = PRODUCTION_ORDER}. Phản hồi không có trường giá vốn.
 */
@RestController
@Profile("api")
@RequestMapping(ProductionOrderController.BASE_PATH)
public class ProductionOrderController {

    static final String BASE_PATH = "/api/production-orders";

    private final ProductionOrderService service;

    ProductionOrderController(ProductionOrderService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<ProductionOrderSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"docDate", "docNo", "startDate", "dueDate", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, q, status, pageQuery.toPageable()))
                .map(ProductionOrderController::summary);
    }

    /** Lập lệnh nháp; {@code materials} trống thì chép định mức từ BOM hiệu lực ở ngày bắt đầu. */
    @PostMapping
    public ResponseEntity<ProductionOrderView> create(@Valid @RequestBody ProductionOrderWriteRequest request) {
        ProductionOrder order = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + order.requireId()))
                .eTag(ETags.of(order))
                .body(view(order));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ProductionOrderView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Sửa lệnh nháp, thay cả nội dung; {@code materials} trống thì chép lại từ BOM. */
    @PutMapping("/{id}")
    public ResponseEntity<ProductionOrderView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ProductionOrderWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), content(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<ProductionOrderView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable ProductionOrderCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; đủ cấp thì giữ nguyên vật liệu, phản hồi kèm các dòng thiếu. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<ProductionOrderApproveView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable ProductionOrderApproveRequest request) {
        ProductionOrderService.Approved approved = service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason());
        return ResponseEntity.ok()
                .eTag(ETags.of(approved.order()))
                .body(new ProductionOrderApproveView(
                        view(approved.order()),
                        approved.shortages().stream()
                                .map(line -> new ProductionOrderShortageView(
                                        line.materialLineId(), line.itemId(), line.required(), line.reserved()))
                                .toList()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<ProductionOrderView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable ProductionOrderCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Đóng lệnh, không mở lại được. Lý do 10–500 ký tự, bắt buộc khi nhập chưa đủ số của lệnh. */
    @PostMapping("/{id}/close")
    public ResponseEntity<ProductionOrderView> close(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ProductionOrderCloseRequest request) {
        return withETag(service.close(
                id,
                ETags.parseIfMatch(ifMatch),
                Objects.requireNonNull(request.closedOn(), "closedOn"),
                request.reason()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static ProductionOrderService.OrderContent content(ProductionOrderWriteRequest request) {
        List<ProductionOrderMaterialRequest> materials = request.materials();
        return new ProductionOrderService.OrderContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.itemId(), "itemId"),
                Objects.requireNonNull(request.quantity(), "quantity"),
                Objects.requireNonNull(request.materialWarehouseId(), "materialWarehouseId"),
                Objects.requireNonNull(request.receiptWarehouseId(), "receiptWarehouseId"),
                Objects.requireNonNull(request.startDate(), "startDate"),
                Objects.requireNonNull(request.dueDate(), "dueDate"),
                request.description().strip(),
                materials == null
                        ? null
                        : materials.stream()
                                .map(line -> new ProductionOrderService.MaterialInput(
                                        Objects.requireNonNull(line.kind(), "kind"),
                                        Objects.requireNonNull(line.itemId(), "itemId"),
                                        Objects.requireNonNull(line.requiredQuantity(), "requiredQuantity"),
                                        line.estimatedUnitValue()))
                                .toList(),
                request.salesOrderLineId());
    }

    private ResponseEntity<ProductionOrderView> withETag(ProductionOrder order) {
        return ResponseEntity.ok().eTag(ETags.of(order)).body(view(order));
    }

    private static ProductionOrderSummaryView summary(ProductionOrder order) {
        return new ProductionOrderSummaryView(
                order.requireId(),
                order.getDocNo(),
                order.getDocDate(),
                order.getOrgUnitId(),
                order.getStatus(),
                order.getItemId(),
                order.getQuantity(),
                order.getStartDate(),
                order.getDueDate(),
                order.getClosedOn(),
                order.getDescription(),
                order.getOpeningRef(),
                Objects.requireNonNull(order.getVersion(), "version"));
    }

    private ProductionOrderView view(ProductionOrder order) {
        ProductionOrderService.Progress progress = service.progress(order.requireId());
        return new ProductionOrderView(
                order.requireId(),
                order.getDocNo(),
                order.getDocDate(),
                order.getOrgUnitId(),
                order.getStatus(),
                order.getItemId(),
                order.getQuantity(),
                order.getBomId(),
                order.getRoutingId(),
                order.getMaterialWarehouseId(),
                order.getReceiptWarehouseId(),
                order.getStartDate(),
                order.getDueDate(),
                order.getDescription(),
                order.getSalesOrderLineId(),
                order.getOpeningRef(),
                progress.received(),
                progress.rejected(),
                order.getClosedOn(),
                order.getClosedBy(),
                order.getCloseReason(),
                order.sortedMaterials().stream()
                        .map(line -> {
                            ProductionOrderService.MaterialProgress done = Objects.requireNonNull(
                                    progress.materials().get(line.requireId()), "materialProgress");
                            return new ProductionOrderMaterialView(
                                    line.requireId(),
                                    line.getLineNo(),
                                    line.getKind(),
                                    line.getItemId(),
                                    line.getRequiredQuantity(),
                                    line.getEstimatedUnitValue(),
                                    done.issued(),
                                    done.returned());
                        })
                        .toList(),
                order.sortedOperations().stream()
                        .map(op -> {
                            ProductionOrderService.OperationProgress done = Objects.requireNonNull(
                                    progress.operations().get(op.requireId()), "operationProgress");
                            return new ProductionOrderOperationView(
                                    op.requireId(),
                                    op.getOpNo(),
                                    op.getName(),
                                    op.getWorkCenterId(),
                                    op.getMachineHours(),
                                    op.getLaborHours(),
                                    op.getPieceRate(),
                                    done.good(),
                                    done.rejected());
                        })
                        .toList(),
                Objects.requireNonNull(order.getVersion(), "version"));
    }

    /**
     * Nội dung lệnh. {@code orgUnitId} là phân xưởng; {@code quantity} theo đơn vị cơ sở của mặt hàng; {@code materials} trống thì chép từ
     * BOM; {@code salesOrderLineId} là dòng đơn bán đang mở của cùng mặt hàng, chỉ để tham chiếu.
     */
    public record ProductionOrderWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID itemId,
            @NotNull BigDecimal quantity,
            @NotNull UUID materialWarehouseId,
            @NotNull UUID receiptWarehouseId,
            @NotNull LocalDate startDate,
            @NotNull LocalDate dueDate,
            @NotBlank @Size(max = 1000) String description,
            @Nullable @Size(max = 200) List<@NotNull @Valid ProductionOrderMaterialRequest> materials,
            @Nullable UUID salesOrderLineId) {}

    /** Dòng định mức cho cả lệnh, đơn vị cơ sở; {@code estimatedUnitValue} chỉ cho phế liệu. */
    public record ProductionOrderMaterialRequest(
            @NotNull BomLineKind kind,
            @NotNull UUID itemId,
            @NotNull BigDecimal requiredQuantity,
            @Nullable BigDecimal estimatedUnitValue) {}

    public record ProductionOrderCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record ProductionOrderApproveRequest(
            @Nullable @Size(max = 500) String comment,
            @Nullable @Size(max = 500) String exceptionReason) {}

    public record ProductionOrderCloseRequest(
            @NotNull LocalDate closedOn,
            @Nullable @Size(max = 500) String reason) {}

    public record ProductionOrderSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID itemId,
            BigDecimal quantity,
            LocalDate startDate,
            LocalDate dueDate,
            @Nullable LocalDate closedOn,
            String description,
            @Nullable String openingRef,
            long version) {}

    /** {@code openingRef}: số lệnh ở sổ cũ của lệnh đang làm đầu kỳ. */
    public record ProductionOrderView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID itemId,
            BigDecimal quantity,
            UUID bomId,
            @Nullable UUID routingId,
            UUID materialWarehouseId,
            UUID receiptWarehouseId,
            LocalDate startDate,
            LocalDate dueDate,
            String description,
            @Nullable UUID salesOrderLineId,
            @Nullable String openingRef,
            BigDecimal receivedQuantity,
            BigDecimal rejectedQuantity,
            @Nullable LocalDate closedOn,
            @Nullable UUID closedBy,
            @Nullable String closeReason,
            List<ProductionOrderMaterialView> materials,
            List<ProductionOrderOperationView> operations,
            long version) {}

    /** Dòng định mức; với phế liệu {@code returnedQuantity} là số đã thu hồi. */
    public record ProductionOrderMaterialView(
            UUID id,
            int lineNo,
            BomLineKind kind,
            UUID itemId,
            BigDecimal requiredQuantity,
            @Nullable BigDecimal estimatedUnitValue,
            BigDecimal issuedQuantity,
            BigDecimal returnedQuantity) {}

    public record ProductionOrderOperationView(
            UUID id,
            int opNo,
            String name,
            UUID workCenterId,
            BigDecimal machineHours,
            BigDecimal laborHours,
            BigDecimal pieceRate,
            BigDecimal goodQuantity,
            BigDecimal rejectedQuantity) {}

    public record ProductionOrderApproveView(ProductionOrderView order, List<ProductionOrderShortageView> shortages) {}

    /** Dòng định mức chưa giữ đủ hàng (đơn vị cơ sở). */
    public record ProductionOrderShortageView(
            UUID materialLineId, UUID itemId, BigDecimal required, BigDecimal reserved) {}
}
