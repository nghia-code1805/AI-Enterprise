package vn.mep.sales.internal.invoice;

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
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Hóa đơn bán ({@code /api/sales-invoices}); quyền kiểm ở {@link SalesInvoiceService}. */
@RestController
@Profile("api")
@RequestMapping(SalesInvoiceController.BASE_PATH)
public class SalesInvoiceController {

    static final String BASE_PATH = "/api/sales-invoices";

    private final SalesInvoiceService service;

    SalesInvoiceController(SalesInvoiceService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<SalesInvoiceSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable EInvoiceStatus einvoiceStatus,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, status, einvoiceStatus, pageQuery.toPageable()))
                .map(SalesInvoiceController::summary);
    }

    /** Lập hóa đơn nháp từ các dòng giao hàng chưa lập hóa đơn của một khách hàng ({@code GET /api/delivery-lines}). */
    @PostMapping
    public ResponseEntity<SalesInvoiceView> create(@Valid @RequestBody SalesInvoiceWriteRequest request) {
        SalesInvoice invoice = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + invoice.requireId()))
                .eTag(ETags.of(invoice))
                .body(view(invoice));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SalesInvoiceView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<SalesInvoiceView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalesInvoiceWriteRequest request) {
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
    public ResponseEntity<SalesInvoiceView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable SalesInvoiceCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì gửi phát hành hóa đơn điện tử. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<SalesInvoiceView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SalesInvoiceApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<SalesInvoiceView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SalesInvoiceCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Gửi lại hóa đơn điện tử phát hành lỗi ({@code einvoiceStatus = FAILED}). */
    @PostMapping("/{id}/reissue")
    public ResponseEntity<SalesInvoiceView> reissue(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.reissue(id, ETags.parseIfMatch(ifMatch)));
    }

    /** Tệp XML của hóa đơn điện tử đã phát hành. */
    @GetMapping(value = "/{id}/einvoice-xml", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<byte[]> einvoiceXml(@PathVariable UUID id) {
        byte[] content = service.einvoiceXml(id);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename("hoa-don-" + id + ".xml")
                                .build()
                                .toString())
                .contentType(MediaType.APPLICATION_XML)
                .body(content);
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static SalesInvoiceService.InvoiceContent content(SalesInvoiceWriteRequest request) {
        return new SalesInvoiceService.InvoiceContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.customerId(), "customerId"),
                request.description().strip(),
                request.lines().stream()
                        .map(line -> new SalesInvoiceService.LineInput(
                                Objects.requireNonNull(line.deliveryLineId(), "deliveryLineId"),
                                Objects.requireNonNull(line.quantity(), "quantity")))
                        .toList());
    }

    private static ResponseEntity<SalesInvoiceView> withETag(SalesInvoice invoice) {
        return ResponseEntity.ok().eTag(ETags.of(invoice)).body(view(invoice));
    }

    private static SalesInvoiceSummaryView summary(SalesInvoice invoice) {
        return new SalesInvoiceSummaryView(
                invoice.requireId(),
                invoice.getDocNo(),
                invoice.getDocDate(),
                invoice.getOrgUnitId(),
                invoice.getStatus(),
                invoice.getCustomerId(),
                invoice.getTotalAmount(),
                invoice.getEinvoiceStatus(),
                invoice.getEinvoiceSeries(),
                invoice.getEinvoiceNo(),
                invoice.getEinvoiceDate(),
                invoice.getDueDate(),
                Objects.requireNonNull(invoice.getVersion(), "version"));
    }

    private static SalesInvoiceView view(SalesInvoice invoice) {
        return new SalesInvoiceView(
                invoice.requireId(),
                invoice.getDocNo(),
                invoice.getDocDate(),
                invoice.getOrgUnitId(),
                invoice.getStatus(),
                invoice.getCustomerId(),
                invoice.getDescription(),
                invoice.getPaymentTermDays(),
                invoice.getAmount(),
                invoice.getVatAmount(),
                invoice.getTotalAmount(),
                invoice.getEinvoiceStatus(),
                invoice.getEinvoiceSeries(),
                invoice.getEinvoiceNo(),
                invoice.getEinvoiceDate(),
                invoice.getEinvoiceLookupCode(),
                invoice.getEinvoiceError(),
                invoice.getDueDate(),
                invoice.sortedLines().stream()
                        .map(line -> new SalesInvoiceLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getDeliveryLineId(),
                                line.getSalesOrderLineId(),
                                line.getItemId(),
                                line.getQuantity(),
                                line.getUnitPrice(),
                                line.getAmount(),
                                line.getVatCategory(),
                                line.getVatRate(),
                                line.getVatAmount()))
                        .toList(),
                Objects.requireNonNull(invoice.getVersion(), "version"));
    }

    public record SalesInvoiceWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID customerId,
            @NotBlank @Size(max = 1000) String description,
            @NotNull @Size(max = 200) List<@NotNull @Valid SalesInvoiceLineRequest> lines) {}

    /** Số lượng theo đơn vị cơ sở của mặt hàng; giá theo đơn bán. */
    public record SalesInvoiceLineRequest(
            @NotNull UUID deliveryLineId, @NotNull BigDecimal quantity) {}

    public record SalesInvoiceCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record SalesInvoiceApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record SalesInvoiceSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID customerId,
            BigDecimal totalAmount,
            @Nullable EInvoiceStatus einvoiceStatus,
            @Nullable String einvoiceSeries,
            @Nullable String einvoiceNo,
            @Nullable LocalDate einvoiceDate,
            @Nullable LocalDate dueDate,
            long version) {}

    public record SalesInvoiceLineView(
            UUID id,
            int lineNo,
            UUID deliveryLineId,
            UUID salesOrderLineId,
            UUID itemId,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount) {}

    public record SalesInvoiceView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID customerId,
            String description,
            int paymentTermDays,
            BigDecimal amount,
            BigDecimal vatAmount,
            BigDecimal totalAmount,
            @Nullable EInvoiceStatus einvoiceStatus,
            @Nullable String einvoiceSeries,
            @Nullable String einvoiceNo,
            @Nullable LocalDate einvoiceDate,
            @Nullable String einvoiceLookupCode,
            @Nullable String einvoiceError,
            @Nullable LocalDate dueDate,
            List<SalesInvoiceLineView> lines,
            long version) {}
}
