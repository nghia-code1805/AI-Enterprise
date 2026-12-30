package vn.mep.sales.internal.returns;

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
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;
import vn.mep.sales.internal.invoice.EInvoiceBuyerView;
import vn.mep.sales.internal.invoice.EInvoiceCancellationView;
import vn.mep.sales.internal.invoice.EInvoiceFailure;
import vn.mep.sales.internal.invoice.EInvoiceStatus;

/** Hàng bán bị trả lại và giảm giá ({@code /api/sales-returns}); quyền kiểm ở {@link SalesReturnService}. */
@RestController
@Profile("api")
@RequestMapping(SalesReturnController.BASE_PATH)
public class SalesReturnController {

    static final String BASE_PATH = "/api/sales-returns";

    private final SalesReturnService service;

    SalesReturnController(SalesReturnService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<SalesReturnSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable SalesReturnKind kind,
            @RequestParam(required = false) @Nullable EInvoiceStatus einvoiceStatus,
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID invoiceId,
            @RequestParam(required = false) @Nullable UUID salesOrderId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new SalesReturnService.Filter(
                                q, status, kind, einvoiceStatus, customerId, orgUnitId, invoiceId, salesOrderId),
                        pageQuery.toPageable()))
                .map(SalesReturnController::summary);
    }

    /** Lập chứng từ nháp của một hóa đơn đã phát hành. */
    @PostMapping
    public ResponseEntity<SalesReturnView> create(@Valid @RequestBody SalesReturnCreateRequest request) {
        SalesReturn salesReturn = service.create(
                Objects.requireNonNull(request.kind(), "kind"),
                Objects.requireNonNull(request.invoiceId(), "invoiceId"),
                content(request.docDate(), request.warehouseId(), request.reason(), request.lines()));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + salesReturn.requireId()))
                .eTag(ETags.of(salesReturn))
                .body(view(salesReturn));
    }

    /** Phần còn trả lại hoặc giảm giá được của từng dòng một hóa đơn đã phát hành. */
    @GetMapping("/returnable-lines")
    public List<SalesReturnService.ReturnableLine> returnableLines(@RequestParam UUID invoiceId) {
        return service.returnableLines(invoiceId);
    }

    @GetMapping("/{id}")
    public ResponseEntity<SalesReturnView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<SalesReturnView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalesReturnUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                content(request.docDate(), request.warehouseId(), request.reason(), request.lines())));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<SalesReturnView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable SalesReturnCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì gửi phát hành hóa đơn điều chỉnh. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<SalesReturnView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SalesReturnApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<SalesReturnView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SalesReturnCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Gửi lại hóa đơn điều chỉnh phát hành lỗi ({@code einvoiceStatus = FAILED}). */
    @PostMapping("/{id}/reissue")
    public ResponseEntity<SalesReturnView> reissue(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.reissue(id, ETags.parseIfMatch(ifMatch)));
    }

    /** Hủy chứng từ đã bị từ chối phát hành hóa đơn điều chỉnh dứt khoát; lý do 10–500 ký tự. */
    @PostMapping("/{id}/cancel")
    public ResponseEntity<SalesReturnView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalesReturnCancelRequest request) {
        return withETag(service.cancel(id, ETags.parseIfMatch(ifMatch), request.reason()));
    }

    /** Tệp XML của hóa đơn điều chỉnh đã phát hành. */
    @GetMapping(value = "/{id}/einvoice-xml", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<byte[]> einvoiceXml(@PathVariable UUID id) {
        byte[] content = service.einvoiceXml(id);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename("hoa-don-dieu-chinh-" + id + ".xml")
                                .build()
                                .toString())
                .contentType(MediaType.APPLICATION_XML)
                .body(content);
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static SalesReturnService.ReturnContent content(
            LocalDate docDate, @Nullable UUID warehouseId, String reason, List<SalesReturnLineRequest> lines) {
        return new SalesReturnService.ReturnContent(
                Objects.requireNonNull(docDate, "docDate"),
                warehouseId,
                reason.strip(),
                lines.stream()
                        .map(line -> new SalesReturnService.LineInput(
                                Objects.requireNonNull(line.invoiceLineId(), "invoiceLineId"),
                                line.quantity(),
                                line.amount()))
                        .toList());
    }

    private static ResponseEntity<SalesReturnView> withETag(SalesReturn salesReturn) {
        return ResponseEntity.ok().eTag(ETags.of(salesReturn)).body(view(salesReturn));
    }

    private static SalesReturnSummaryView summary(SalesReturn salesReturn) {
        return new SalesReturnSummaryView(
                salesReturn.requireId(),
                salesReturn.getDocNo(),
                salesReturn.getDocDate(),
                salesReturn.getOrgUnitId(),
                salesReturn.getStatus(),
                salesReturn.getKind(),
                salesReturn.getInvoiceId(),
                salesReturn.getCustomerId(),
                salesReturn.getReason(),
                salesReturn.getTotalAmount(),
                salesReturn.getEinvoiceStatus(),
                salesReturn.getEinvoiceFailure(),
                salesReturn.getEinvoiceSeries(),
                salesReturn.getEinvoiceNo(),
                salesReturn.getEinvoiceDate(),
                salesReturn.getCancelledAt(),
                Objects.requireNonNull(salesReturn.getVersion(), "version"));
    }

    private static SalesReturnView view(SalesReturn salesReturn) {
        return new SalesReturnView(
                salesReturn.requireId(),
                salesReturn.getDocNo(),
                salesReturn.getDocDate(),
                salesReturn.getOrgUnitId(),
                salesReturn.getStatus(),
                salesReturn.getKind(),
                salesReturn.getInvoiceId(),
                salesReturn.getCustomerId(),
                salesReturn.getWarehouseId(),
                salesReturn.getReason(),
                salesReturn.getAmount(),
                salesReturn.getVatAmount(),
                salesReturn.getTotalAmount(),
                salesReturn.getEinvoiceStatus(),
                salesReturn.getEinvoiceFailure(),
                salesReturn.getEinvoiceSeries(),
                salesReturn.getEinvoiceNo(),
                salesReturn.getEinvoiceDate(),
                salesReturn.getEinvoiceLookupCode(),
                salesReturn.getEinvoiceError(),
                EInvoiceBuyerView.of(
                        salesReturn.getBuyerName(), salesReturn.getBuyerTaxCode(), salesReturn.getBuyerAddress()),
                EInvoiceCancellationView.of(
                        salesReturn.getCancelledAt(), salesReturn.getCancelledBy(), salesReturn.getCancelReason()),
                salesReturn.sortedLines().stream()
                        .map(line -> new SalesReturnLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getInvoiceLineId(),
                                line.getItemId(),
                                line.getQuantity(),
                                salesReturn.received(line.requireId()),
                                line.getAmount(),
                                line.getVatRate(),
                                line.getVatAmount()))
                        .toList(),
                Objects.requireNonNull(salesReturn.getVersion(), "version"));
    }

    /** {@code kind} và {@code invoiceId} không đổi được sau khi lập; {@code warehouseId} chỉ khi trả lại hàng. */
    public record SalesReturnCreateRequest(
            @NotNull SalesReturnKind kind,
            @NotNull UUID invoiceId,
            @NotNull LocalDate docDate,
            @Nullable UUID warehouseId,
            @NotBlank @Size(max = 500) String reason,
            @NotNull @Size(max = 200) List<@NotNull @Valid SalesReturnLineRequest> lines) {}

    public record SalesReturnUpdateRequest(
            @NotNull LocalDate docDate,
            @Nullable UUID warehouseId,
            @NotBlank @Size(max = 500) String reason,
            @NotNull @Size(max = 200) List<@NotNull @Valid SalesReturnLineRequest> lines) {}

    /** Trả lại hàng nhập {@code quantity} (đơn vị cơ sở); giảm giá nhập {@code amount} (VND trước thuế). */
    public record SalesReturnLineRequest(
            @NotNull UUID invoiceLineId,
            @Nullable BigDecimal quantity,
            @Nullable BigDecimal amount) {}

    public record SalesReturnCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record SalesReturnApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /** Lý do hủy, 10–500 ký tự. */
    public record SalesReturnCancelRequest(@Nullable String reason) {}

    public record SalesReturnSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            SalesReturnKind kind,
            UUID invoiceId,
            UUID customerId,
            String reason,
            BigDecimal totalAmount,
            @Nullable EInvoiceStatus einvoiceStatus,
            @Nullable EInvoiceFailure einvoiceFailure,
            @Nullable String einvoiceSeries,
            @Nullable String einvoiceNo,
            @Nullable LocalDate einvoiceDate,
            @Nullable Instant cancelledAt,
            long version) {}

    /** {@code receivedQuantity}: số đã về kho; trống với giảm giá. */
    public record SalesReturnLineView(
            UUID id,
            int lineNo,
            UUID invoiceLineId,
            UUID itemId,
            @Nullable BigDecimal quantity,
            @Nullable BigDecimal receivedQuantity,
            BigDecimal amount,
            BigDecimal vatRate,
            BigDecimal vatAmount) {}

    public record SalesReturnView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            SalesReturnKind kind,
            UUID invoiceId,
            UUID customerId,
            @Nullable UUID warehouseId,
            String reason,
            BigDecimal amount,
            BigDecimal vatAmount,
            BigDecimal totalAmount,
            @Nullable EInvoiceStatus einvoiceStatus,
            @Nullable EInvoiceFailure einvoiceFailure,
            @Nullable String einvoiceSeries,
            @Nullable String einvoiceNo,
            @Nullable LocalDate einvoiceDate,
            @Nullable String einvoiceLookupCode,
            @Nullable String einvoiceError,
            @Nullable EInvoiceBuyerView buyer,
            @Nullable EInvoiceCancellationView cancellation,
            List<SalesReturnLineView> lines,
            long version) {}
}
