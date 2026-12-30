package vn.mep.sales.internal.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
import vn.mep.sales.internal.pricelist.SalesLinePricing;

/** Đơn bán ({@code /api/sales-orders}); quyền kiểm ở {@link SalesOrderService}. */
@RestController
@Profile("api")
@RequestMapping(SalesOrderController.BASE_PATH)
public class SalesOrderController {

    static final String BASE_PATH = "/api/sales-orders";

    private final SalesOrderService service;

    SalesOrderController(SalesOrderService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<SalesOrderSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID warehouseId,
            @RequestParam(required = false) @Nullable UUID quotationId,
            @RequestParam(defaultValue = "false") boolean awaitingDelivery,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new SalesOrderService.Filter(
                                q, status, customerId, orgUnitId, warehouseId, quotationId, awaitingDelivery),
                        pageQuery.toPageable()))
                .map(SalesOrderController::summary);
    }

    @PostMapping
    public ResponseEntity<SalesOrderView> create(@Valid @RequestBody SalesOrderWriteRequest request) {
        return created(service.create(content(request)));
    }

    /** Lập đơn nháp từ báo giá đã duyệt (dòng, đơn giá, chiết khấu chép từ báo giá). */
    @PostMapping("/from-quotation")
    public ResponseEntity<SalesOrderView> createFromQuotation(
            @Valid @RequestBody SalesOrderFromQuotationRequest request) {
        return created(service.createFromQuotation(new SalesOrderService.FromQuotationInput(
                Objects.requireNonNull(request.quotationId(), "quotationId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.warehouseId(), "warehouseId"),
                request.deliveryDate(),
                request.description())));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SalesOrderView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<SalesOrderView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalesOrderWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), content(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    /** Trình; phản hồi kèm mặt hàng thiếu so với số có thể bán (cảnh báo, không chặn). */
    @PostMapping("/{id}/submit")
    public ResponseEntity<SalesOrderSubmitView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable SalesOrderCommentRequest request) {
        SalesOrderService.Submitted submitted = service.submit(id, request == null ? null : request.comment());
        return ResponseEntity.ok()
                .eTag(ETags.of(submitted.order()))
                .body(new SalesOrderSubmitView(
                        view(submitted.order()),
                        submitted.shortages().stream()
                                .map(shortage -> new SalesOrderShortageView(
                                        shortage.itemId(), shortage.required(), shortage.available()))
                                .toList()));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<SalesOrderView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SalesOrderApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<SalesOrderView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SalesOrderCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Đóng đơn đã duyệt: nhả giữ hàng, không giao thêm. Lý do 10–500 ký tự. */
    @PostMapping("/{id}/close")
    public ResponseEntity<SalesOrderView> close(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalesOrderCloseRequest request) {
        return withETag(service.close(id, ETags.parseIfMatch(ifMatch), request.reason()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static SalesOrderService.OrderContent content(SalesOrderWriteRequest request) {
        return new SalesOrderService.OrderContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.customerId(), "customerId"),
                Objects.requireNonNull(request.warehouseId(), "warehouseId"),
                request.deliveryDate(),
                request.description().strip(),
                request.lines().stream()
                        .map(line -> new SalesLinePricing.LineInput(
                                Objects.requireNonNull(line.itemId(), "itemId"),
                                Objects.requireNonNull(line.uomId(), "uomId"),
                                Objects.requireNonNull(line.quantity(), "quantity"),
                                line.unitPrice(),
                                line.discountPercent()))
                        .toList());
    }

    private ResponseEntity<SalesOrderView> created(SalesOrder order) {
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + order.requireId()))
                .eTag(ETags.of(order))
                .body(view(order));
    }

    private ResponseEntity<SalesOrderView> withETag(SalesOrder order) {
        return ResponseEntity.ok().eTag(ETags.of(order)).body(view(order));
    }

    private static SalesOrderSummaryView summary(SalesOrder order) {
        return new SalesOrderSummaryView(
                order.requireId(),
                order.getDocNo(),
                order.getDocDate(),
                order.getOrgUnitId(),
                order.getStatus(),
                order.getCustomerId(),
                order.getWarehouseId(),
                order.getOpeningRef(),
                order.getDescription(),
                order.getTotalAmount(),
                order.getExceptionReason(),
                order.isClosed(),
                order.getDeliveryProgress(),
                Objects.requireNonNull(order.getVersion(), "version"));
    }

    private SalesOrderView view(SalesOrder order) {
        Map<UUID, SalesOrderService.LineCounters> counters = service.counters(order);
        return new SalesOrderView(
                order.requireId(),
                order.getDocNo(),
                order.getDocDate(),
                order.getOrgUnitId(),
                order.getStatus(),
                order.getCustomerId(),
                order.getWarehouseId(),
                order.getQuotationId(),
                order.getOpeningRef(),
                order.getDeliveryDate(),
                order.getDescription(),
                order.getAmount(),
                order.getVatAmount(),
                order.getTotalAmount(),
                order.getExceptionReason(),
                order.getCreditLimit(),
                order.getCreditExposure(),
                order.getClosedAt(),
                order.getClosedBy(),
                order.getCloseReason(),
                DeliveryProgress.of(
                        counters.values().stream()
                                .anyMatch(line -> line.delivered().signum() > 0),
                        order.sortedLines().stream().anyMatch(line -> {
                            SalesOrderService.LineCounters counted = counters.get(line.requireId());
                            return counted == null || counted.delivered().compareTo(line.getBaseQuantity()) < 0;
                        })),
                order.sortedLines().stream()
                        .map(line -> {
                            SalesOrderService.LineCounters counted = counters.get(line.requireId());
                            return new SalesOrderLineView(
                                    line.requireId(),
                                    line.getLineNo(),
                                    line.getItemId(),
                                    line.getUomId(),
                                    line.getQuantity(),
                                    line.getBaseQuantity(),
                                    line.getUnitPrice(),
                                    line.getDiscountPercent(),
                                    line.getAmount(),
                                    line.getVatCategory(),
                                    line.getVatRate(),
                                    line.getVatAmount(),
                                    counted == null ? line.getReservedQuantity() : counted.reserved(),
                                    counted == null ? line.getDeliveredQuantity() : counted.delivered(),
                                    counted == null ? line.getInvoicedQuantity() : counted.invoiced());
                        })
                        .toList(),
                Objects.requireNonNull(order.getVersion(), "version"));
    }

    public record SalesOrderWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID customerId,
            @NotNull UUID warehouseId,
            @Nullable LocalDate deliveryDate,
            @NotBlank @Size(max = 1000) String description,
            @NotNull @Size(max = 200) List<@NotNull @Valid SalesOrderLineRequest> lines) {}

    /** Đơn giá trống thì lấy từ bảng giá; chiết khấu là phần trăm, trống là 0. */
    public record SalesOrderLineRequest(
            @NotNull UUID itemId,
            @NotNull UUID uomId,
            @NotNull BigDecimal quantity,
            @Nullable BigDecimal unitPrice,
            @Nullable BigDecimal discountPercent) {}

    public record SalesOrderFromQuotationRequest(
            @NotNull UUID quotationId,
            @NotNull LocalDate docDate,
            @NotNull UUID warehouseId,
            @Nullable LocalDate deliveryDate,
            @Nullable @Size(max = 1000) String description) {}

    public record SalesOrderCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record SalesOrderApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record SalesOrderCloseRequest(@Nullable String reason) {}

    public record SalesOrderSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID customerId,
            UUID warehouseId,
            @Nullable String openingRef,
            String description,
            BigDecimal totalAmount,
            @Nullable ExceptionReason exceptionReason,
            boolean closed,
            DeliveryProgress deliveryProgress,
            long version) {}

    public record SalesOrderLineView(
            UUID id,
            int lineNo,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            BigDecimal unitPrice,
            BigDecimal discountPercent,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount,
            BigDecimal reservedQuantity,
            BigDecimal deliveredQuantity,
            BigDecimal invoicedQuantity) {}

    public record SalesOrderView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID customerId,
            UUID warehouseId,
            @Nullable UUID quotationId,
            @Nullable String openingRef,
            @Nullable LocalDate deliveryDate,
            String description,
            BigDecimal amount,
            BigDecimal vatAmount,
            BigDecimal totalAmount,
            @Nullable ExceptionReason exceptionReason,
            @Nullable BigDecimal creditLimit,
            @Nullable BigDecimal creditExposure,
            @Nullable Instant closedAt,
            @Nullable UUID closedBy,
            @Nullable String closeReason,
            DeliveryProgress deliveryProgress,
            List<SalesOrderLineView> lines,
            long version) {}

    public record SalesOrderShortageView(UUID itemId, BigDecimal required, BigDecimal available) {}

    public record SalesOrderSubmitView(SalesOrderView order, List<SalesOrderShortageView> shortages) {}
}
