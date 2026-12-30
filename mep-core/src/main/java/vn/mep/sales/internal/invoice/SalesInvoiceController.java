package vn.mep.sales.internal.invoice;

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
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable InvoiceKind kind,
            @RequestParam(required = false) @Nullable EInvoiceStatus einvoiceStatus,
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID salesOrderId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new SalesInvoiceService.Filter(
                                q, status, kind, einvoiceStatus, customerId, orgUnitId, salesOrderId),
                        pageQuery.toPageable()))
                .map(SalesInvoiceController::summary);
    }

    /**
     * Lập hóa đơn nháp: bán hàng từ các dòng giao hàng chưa lập hóa đơn của một khách hàng ({@code GET /api/delivery-lines}), hoặc thu nhập
     * khác ({@code kind = OTHER_INCOME}) từ các dòng ghi tay.
     */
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

    /** Hủy hóa đơn đã bị từ chối phát hành dứt khoát; lý do 10–500 ký tự. */
    @PostMapping("/{id}/cancel")
    public ResponseEntity<SalesInvoiceView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalesInvoiceCancelRequest request) {
        return withETag(service.cancel(id, ETags.parseIfMatch(ifMatch), request.reason()));
    }

    /** Lập hóa đơn nháp thay thế hóa đơn {@code id} đã phát hành có sai sót (Thông tư 91/2026 Điều 10). */
    @PostMapping("/{id}/replace")
    public ResponseEntity<SalesInvoiceView> replace(
            @PathVariable UUID id, @Valid @RequestBody SalesInvoiceReplacementRequest request) {
        SalesInvoice invoice = service.replace(id, replacement(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + invoice.requireId()))
                .eTag(ETags.of(invoice))
                .body(view(invoice));
    }

    /** Sửa bản nháp của hóa đơn thay thế {@code id}. */
    @PutMapping("/{id}/replacement")
    public ResponseEntity<SalesInvoiceView> updateReplacement(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SalesInvoiceReplacementRequest request) {
        return withETag(service.updateReplacement(id, ETags.parseIfMatch(ifMatch), replacement(request)));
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
        InvoiceKind kind = request.kind();
        List<SalesInvoiceLineRequest> lines = request.lines();
        List<IncomeLines.Input> income = incomeLines(request.incomeLines());
        return new SalesInvoiceService.InvoiceContent(
                kind == null ? InvoiceKind.GOODS : kind,
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.customerId(), "customerId"),
                request.description().strip(),
                lines == null
                        ? List.of()
                        : lines.stream()
                                .map(line -> new SalesInvoiceService.LineInput(
                                        Objects.requireNonNull(line.deliveryLineId(), "deliveryLineId"),
                                        Objects.requireNonNull(line.quantity(), "quantity")))
                                .toList(),
                income == null ? List.of() : income);
    }

    private static @Nullable List<IncomeLines.Input> incomeLines(@Nullable List<SalesInvoiceIncomeLineRequest> lines) {
        return lines == null
                ? null
                : lines.stream()
                        .map(line -> new IncomeLines.Input(
                                line.description().strip(),
                                line.unit().strip(),
                                Objects.requireNonNull(line.quantity(), "quantity"),
                                Objects.requireNonNull(line.unitPrice(), "unitPrice"),
                                Objects.requireNonNull(line.vatCategory(), "vatCategory"),
                                stripped(line.accountCode())))
                        .toList();
    }

    private static SalesInvoiceService.ReplacementInput replacement(SalesInvoiceReplacementRequest request) {
        List<SalesInvoiceReplacementLineRequest> lines = request.lines();
        return new SalesInvoiceService.ReplacementInput(
                request.docDate(),
                stripped(request.description()),
                request.reason(),
                stripped(request.agreementNo()),
                request.agreementDate(),
                lines == null
                        ? List.of()
                        : lines.stream()
                                .map(line -> new InvoiceReplacements.LineChange(
                                        Objects.requireNonNull(line.deliveryLineId(), "deliveryLineId"),
                                        Objects.requireNonNull(line.unitPrice(), "unitPrice"),
                                        Objects.requireNonNull(line.vatCategory(), "vatCategory")))
                                .toList(),
                incomeLines(request.incomeLines()));
    }

    private static @Nullable String stripped(@Nullable String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static @Nullable SalesInvoiceReplacementView replacementView(SalesInvoice invoice) {
        UUID replacesId = invoice.getReplacesId();
        return replacesId == null
                ? null
                : new SalesInvoiceReplacementView(
                        replacesId,
                        Objects.requireNonNull(invoice.getReplacementReason(), "replacementReason"),
                        invoice.getAgreementNo(),
                        invoice.getAgreementDate(),
                        Objects.requireNonNull(invoice.getTaxDate(), "taxDate"));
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
                invoice.getKind(),
                invoice.getStatus(),
                invoice.getCustomerId(),
                invoice.getDescription(),
                invoice.getTotalAmount(),
                invoice.getEinvoiceStatus(),
                invoice.getEinvoiceFailure(),
                invoice.getEinvoiceSeries(),
                invoice.getEinvoiceNo(),
                invoice.getEinvoiceDate(),
                invoice.getDueDate(),
                invoice.getReplacesId(),
                invoice.getReplacementId(),
                invoice.getCancelledAt(),
                Objects.requireNonNull(invoice.getVersion(), "version"));
    }

    private static SalesInvoiceView view(SalesInvoice invoice) {
        return new SalesInvoiceView(
                invoice.requireId(),
                invoice.getDocNo(),
                invoice.getDocDate(),
                invoice.getOrgUnitId(),
                invoice.getKind(),
                invoice.getStatus(),
                invoice.getCustomerId(),
                invoice.getDescription(),
                invoice.getPaymentTermDays(),
                invoice.getAmount(),
                invoice.getVatAmount(),
                invoice.getTotalAmount(),
                invoice.getEinvoiceStatus(),
                invoice.getEinvoiceFailure(),
                invoice.getEinvoiceSeries(),
                invoice.getEinvoiceNo(),
                invoice.getEinvoiceDate(),
                invoice.getEinvoiceLookupCode(),
                invoice.getEinvoiceError(),
                invoice.getDueDate(),
                EInvoiceBuyerView.of(invoice.getBuyerName(), invoice.getBuyerTaxCode(), invoice.getBuyerAddress()),
                replacementView(invoice),
                invoice.getReplacementId(),
                EInvoiceCancellationView.of(
                        invoice.getCancelledAt(), invoice.getCancelledBy(), invoice.getCancelReason()),
                invoice.sortedLines().stream()
                        .map(line -> new SalesInvoiceLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getDeliveryLineId(),
                                line.getSalesOrderLineId(),
                                invoice.delivery(line.getDeliveryLineId()).getSalesOrderId(),
                                invoice.delivery(line.getDeliveryLineId()).getStockMoveId(),
                                invoice.delivery(line.getDeliveryLineId()).getDeliveredOn(),
                                line.getItemId(),
                                line.getQuantity(),
                                line.getUnitPrice(),
                                line.getAmount(),
                                line.getVatCategory(),
                                line.getVatRate(),
                                line.getVatAmount()))
                        .toList(),
                invoice.sortedIncomeLines().stream()
                        .map(line -> new SalesInvoiceIncomeLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getDescription(),
                                line.getUnit(),
                                line.getQuantity(),
                                line.getUnitPrice(),
                                line.getAmount(),
                                line.getVatCategory(),
                                line.getVatRate(),
                                line.getVatAmount(),
                                line.getAccountCode()))
                        .toList(),
                Objects.requireNonNull(invoice.getVersion(), "version"));
    }

    /** {@code kind} trống là {@code GOODS}: gửi {@code lines}; {@code OTHER_INCOME}: gửi {@code incomeLines}. */
    public record SalesInvoiceWriteRequest(
            @Nullable InvoiceKind kind,
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID customerId,
            @NotBlank @Size(max = 1000) String description,
            @Nullable @Size(max = 200) List<@NotNull @Valid SalesInvoiceLineRequest> lines,
            @Nullable @Size(max = 200) List<@NotNull @Valid SalesInvoiceIncomeLineRequest> incomeLines) {}

    /** Dòng ghi tay của hóa đơn thu nhập khác: đơn giá trước thuế; {@code accountCode} trống là 711. */
    public record SalesInvoiceIncomeLineRequest(
            @NotBlank @Size(max = 500) String description,
            @NotBlank @Size(max = 50) String unit,
            @NotNull BigDecimal quantity,
            @NotNull BigDecimal unitPrice,
            @NotNull VatCategory vatCategory,
            @Nullable @Size(max = 20) String accountCode) {}

    /** Số lượng theo đơn vị cơ sở của mặt hàng; giá theo đơn bán. */
    public record SalesInvoiceLineRequest(
            @NotNull UUID deliveryLineId, @NotNull BigDecimal quantity) {}

    public record SalesInvoiceCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record SalesInvoiceApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    /** Lý do hủy, 10–500 ký tự. */
    public record SalesInvoiceCancelRequest(@Nullable String reason) {}

    /**
     * Hóa đơn thay thế: {@code docDate} trống là hôm nay, {@code description} trống thì giữ như hóa đơn cũ. {@code agreementNo} và
     * {@code agreementDate} bắt buộc lúc trình khi người mua có mã số thuế. Dòng không nêu ở {@code lines} giữ như hóa đơn cũ;
     * {@code incomeLines} (chỉ hóa đơn thu nhập khác) thay cả bộ dòng, trống là giữ như cũ.
     */
    public record SalesInvoiceReplacementRequest(
            @Nullable LocalDate docDate,
            @Nullable @Size(max = 1000) String description,
            @NotNull String reason,
            @Nullable @Size(max = 50) String agreementNo,
            @Nullable LocalDate agreementDate,
            @Nullable @Size(max = 200) List<@NotNull @Valid SalesInvoiceReplacementLineRequest> lines,
            @Nullable @Size(max = 200) List<@NotNull @Valid SalesInvoiceIncomeLineRequest> incomeLines) {}

    /** Đơn giá trước thuế theo đơn vị cơ sở và loại thuế đúng của một dòng; số lượng và lần giao không đổi. */
    public record SalesInvoiceReplacementLineRequest(
            @NotNull UUID deliveryLineId,
            @NotNull BigDecimal unitPrice,
            @NotNull VatCategory vatCategory) {}

    /** Phần riêng của hóa đơn thay thế; {@code taxDate} là ngày tra thuế suất, tức ngày của hóa đơn đầu tiên. */
    public record SalesInvoiceReplacementView(
            UUID replacesId,
            String reason,
            @Nullable String agreementNo,
            @Nullable LocalDate agreementDate,
            LocalDate taxDate) {}

    /** {@code replacementId}: hóa đơn thay thế đang có, kể cả bản nháp. */
    public record SalesInvoiceSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            InvoiceKind kind,
            DocumentStatus status,
            UUID customerId,
            String description,
            BigDecimal totalAmount,
            @Nullable EInvoiceStatus einvoiceStatus,
            @Nullable EInvoiceFailure einvoiceFailure,
            @Nullable String einvoiceSeries,
            @Nullable String einvoiceNo,
            @Nullable LocalDate einvoiceDate,
            @Nullable LocalDate dueDate,
            @Nullable UUID replacesId,
            @Nullable UUID replacementId,
            @Nullable Instant cancelledAt,
            long version) {}

    public record SalesInvoiceLineView(
            UUID id,
            int lineNo,
            UUID deliveryLineId,
            UUID salesOrderLineId,
            UUID salesOrderId,
            UUID stockMoveId,
            LocalDate deliveredOn,
            UUID itemId,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount) {}

    public record SalesInvoiceIncomeLineView(
            UUID id,
            int lineNo,
            String description,
            String unit,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount,
            String accountCode) {}

    public record SalesInvoiceView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            InvoiceKind kind,
            DocumentStatus status,
            UUID customerId,
            String description,
            int paymentTermDays,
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
            @Nullable LocalDate dueDate,
            @Nullable EInvoiceBuyerView buyer,
            @Nullable SalesInvoiceReplacementView replacement,
            @Nullable UUID replacementId,
            @Nullable EInvoiceCancellationView cancellation,
            List<SalesInvoiceLineView> lines,
            List<SalesInvoiceIncomeLineView> incomeLines,
            long version) {}
}
