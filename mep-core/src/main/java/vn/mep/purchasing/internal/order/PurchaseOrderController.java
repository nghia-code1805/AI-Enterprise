package vn.mep.purchasing.internal.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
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
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;
import vn.mep.purchasing.internal.PriceVisibility;

/**
 * Đơn mua ({@code /api/purchase-orders}); quyền kiểm ở {@link PurchaseOrderService}. Giá (đơn giá, chiết khấu, thành tiền,
 * thuế, tổng) là {@code null} khi người xem thiếu {@code purchasing.price:read} (mục 10.1).
 */
@RestController
@Profile("api")
@RequestMapping(PurchaseOrderController.BASE_PATH)
public class PurchaseOrderController {

    static final String BASE_PATH = "/api/purchase-orders";

    private final PurchaseOrderService service;
    private final PurchaseOrderPrint print;

    PurchaseOrderController(PurchaseOrderService service, PurchaseOrderPrint print) {
        this.service = service;
        this.print = print;
    }

    @GetMapping
    public PageResult<PurchaseOrderSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID supplierId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID warehouseId,
            @RequestParam(required = false) @Nullable UUID requisitionId,
            @RequestParam(defaultValue = "false") boolean awaitingReceipt,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        boolean price = PriceVisibility.visible();
        return PageResult.of(service.page(
                        from,
                        to,
                        new PurchaseOrderService.Filter(
                                q, status, supplierId, orgUnitId, warehouseId, requisitionId, awaitingReceipt),
                        pageQuery.toPageable()))
                .map(order -> summary(order, price));
    }

    @PostMapping
    public ResponseEntity<PurchaseOrderView> create(@Valid @RequestBody PurchaseOrderWriteRequest request) {
        return created(service.create(content(request)));
    }

    /** Lập đơn nháp từ đề nghị mua đã duyệt (dòng chép từ đề nghị, đơn giá 0). */
    @PostMapping("/from-requisition")
    public ResponseEntity<PurchaseOrderView> createFromRequisition(
            @Valid @RequestBody PurchaseOrderFromRequisitionRequest request) {
        return created(service.createFromRequisition(new PurchaseOrderService.FromRequisitionInput(
                Objects.requireNonNull(request.requisitionId(), "requisitionId"),
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.supplierId(), "supplierId"),
                Objects.requireNonNull(request.warehouseId(), "warehouseId"),
                request.description())));
    }

    @GetMapping("/{id}")
    public ResponseEntity<PurchaseOrderView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<PurchaseOrderView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PurchaseOrderWriteRequest request) {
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
    public ResponseEntity<PurchaseOrderView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable PurchaseOrderCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<PurchaseOrderView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable PurchaseOrderApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<PurchaseOrderView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable PurchaseOrderCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Đóng đơn đã duyệt: không nhận thêm hàng. Lý do 10–500 ký tự. */
    @PostMapping("/{id}/close")
    public ResponseEntity<PurchaseOrderView> close(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PurchaseOrderCloseRequest request) {
        return withETag(service.close(id, ETags.parseIfMatch(ifMatch), request.reason()));
    }

    /** Bản in PDF, dựng lúc hỏi; chưa duyệt thì có dòng báo bản nháp (ADR 0075). */
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id) {
        return print.pdf(id).toResponse();
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static PurchaseOrderService.OrderContent content(PurchaseOrderWriteRequest request) {
        return new PurchaseOrderService.OrderContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.supplierId(), "supplierId"),
                Objects.requireNonNull(request.warehouseId(), "warehouseId"),
                request.description().strip(),
                request.lines().stream()
                        .map(line -> new PurchaseOrderService.LineInput(
                                Objects.requireNonNull(line.itemId(), "itemId"),
                                Objects.requireNonNull(line.uomId(), "uomId"),
                                Objects.requireNonNull(line.quantity(), "quantity"),
                                Objects.requireNonNull(line.unitPrice(), "unitPrice"),
                                line.discountAmount(),
                                line.expectedDate()))
                        .toList());
    }

    private static ResponseEntity<PurchaseOrderView> created(PurchaseOrder order) {
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + order.requireId()))
                .eTag(ETags.of(order))
                .body(view(order, PriceVisibility.visible()));
    }

    private static ResponseEntity<PurchaseOrderView> withETag(PurchaseOrder order) {
        return ResponseEntity.ok().eTag(ETags.of(order)).body(view(order, PriceVisibility.visible()));
    }

    private static @Nullable BigDecimal shown(BigDecimal value, boolean price) {
        return price ? value : null;
    }

    private static PurchaseOrderSummaryView summary(PurchaseOrder order, boolean price) {
        return new PurchaseOrderSummaryView(
                order.requireId(),
                order.getDocNo(),
                order.getDocDate(),
                order.getOrgUnitId(),
                order.getStatus(),
                order.getSupplierId(),
                order.getWarehouseId(),
                order.getOpeningRef(),
                order.getDescription(),
                shown(order.getTotalAmount(), price),
                order.isClosed(),
                order.getReceiptProgress(),
                Objects.requireNonNull(order.getVersion(), "version"));
    }

    private static PurchaseOrderView view(PurchaseOrder order, boolean price) {
        return new PurchaseOrderView(
                order.requireId(),
                order.getDocNo(),
                order.getDocDate(),
                order.getOrgUnitId(),
                order.getStatus(),
                order.getSupplierId(),
                order.getWarehouseId(),
                order.getRequisitionId(),
                order.getRfqId(),
                order.getOpeningRef(),
                order.getDescription(),
                shown(order.getAmount(), price),
                shown(order.getVatAmount(), price),
                shown(order.getTotalAmount(), price),
                order.getClosedAt(),
                order.getClosedBy(),
                order.getCloseReason(),
                order.getReceiptProgress(),
                order.sortedLines().stream()
                        .map(line -> new PurchaseOrderLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getItemId(),
                                line.getUomId(),
                                line.getQuantity(),
                                line.getBaseQuantity(),
                                shown(line.getUnitPrice(), price),
                                shown(line.getDiscountAmount(), price),
                                shown(line.getAmount(), price),
                                line.getVatCategory(),
                                line.getVatRate(),
                                shown(line.getVatAmount(), price),
                                line.getReceivedQuantity(),
                                line.getRejectedQuantity(),
                                line.getExpectedDate()))
                        .toList(),
                Objects.requireNonNull(order.getVersion(), "version"));
    }

    public record PurchaseOrderWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID supplierId,
            @NotNull UUID warehouseId,
            @NotBlank @Size(max = 1000) String description,
            @NotNull @Size(max = 200) List<@NotNull @Valid PurchaseOrderLineRequest> lines) {}

    public record PurchaseOrderLineRequest(
            @NotNull UUID itemId,
            @NotNull UUID uomId,
            @NotNull BigDecimal quantity,
            @NotNull BigDecimal unitPrice,
            @Nullable BigDecimal discountAmount,
            @Nullable LocalDate expectedDate) {}

    public record PurchaseOrderFromRequisitionRequest(
            @NotNull UUID requisitionId,
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID supplierId,
            @NotNull UUID warehouseId,
            @Nullable @Size(max = 1000) String description) {}

    public record PurchaseOrderCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record PurchaseOrderApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record PurchaseOrderCloseRequest(@Nullable String reason) {}

    public record PurchaseOrderSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID supplierId,
            UUID warehouseId,
            @Nullable String openingRef,
            String description,
            @Nullable BigDecimal totalAmount,
            boolean closed,
            ReceiptProgress receiptProgress,
            long version) {}

    public record PurchaseOrderLineView(
            UUID id,
            int lineNo,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            @Nullable BigDecimal unitPrice,
            @Nullable BigDecimal discountAmount,
            @Nullable BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            @Nullable BigDecimal vatAmount,
            BigDecimal receivedQuantity,
            BigDecimal rejectedQuantity,
            @Nullable LocalDate expectedDate) {}

    public record PurchaseOrderView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID supplierId,
            UUID warehouseId,
            @Nullable UUID requisitionId,
            @Nullable UUID rfqId,
            @Nullable String openingRef,
            String description,
            @Nullable BigDecimal amount,
            @Nullable BigDecimal vatAmount,
            @Nullable BigDecimal totalAmount,
            @Nullable Instant closedAt,
            @Nullable UUID closedBy,
            @Nullable String closeReason,
            ReceiptProgress receiptProgress,
            List<PurchaseOrderLineView> lines,
            long version) {}
}
