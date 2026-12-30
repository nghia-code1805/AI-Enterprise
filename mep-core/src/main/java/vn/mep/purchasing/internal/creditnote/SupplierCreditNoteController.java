package vn.mep.purchasing.internal.creditnote;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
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
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;
import vn.mep.purchasing.internal.PriceVisibility;

/**
 * Chứng từ giảm công nợ nhà cung cấp ({@code /api/supplier-credit-notes}, ADR 0068); quyền kiểm ở {@link SupplierCreditNoteService}. Số tiền
 * là {@code null} khi người xem thiếu {@code purchasing.price:read}.
 */
@RestController
@Profile("api")
@RequestMapping(SupplierCreditNoteController.BASE_PATH)
public class SupplierCreditNoteController {

    static final String BASE_PATH = "/api/supplier-credit-notes";

    private final SupplierCreditNoteService service;

    SupplierCreditNoteController(SupplierCreditNoteService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<SupplierCreditNoteSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID supplierId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable UUID supplierInvoiceId,
            @RequestParam(required = false) @Nullable UUID purchaseOrderId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        boolean price = PriceVisibility.visible();
        return PageResult.of(service.page(
                        from,
                        to,
                        new SupplierCreditNoteService.Filter(
                                q, status, supplierId, orgUnitId, supplierInvoiceId, purchaseOrderId),
                        pageQuery.toPageable()))
                .map(note -> summary(note, price));
    }

    @PostMapping
    public ResponseEntity<SupplierCreditNoteView> create(@Valid @RequestBody SupplierCreditNoteWriteRequest request) {
        return created(service.create(content(request)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SupplierCreditNoteView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<SupplierCreditNoteView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SupplierCreditNoteWriteRequest request) {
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
    public ResponseEntity<SupplierCreditNoteView> submit(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) @Nullable SupplierCreditNoteCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<SupplierCreditNoteView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SupplierCreditNoteApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<SupplierCreditNoteView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable SupplierCreditNoteCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Lập phiếu đảo nháp của chứng từ đã ghi sổ. */
    @PostMapping("/{id}/reverse")
    public ResponseEntity<SupplierCreditNoteView> reverse(
            @PathVariable UUID id, @Valid @RequestBody SupplierCreditNoteReverseRequest request) {
        return created(service.reverse(id, request.docDate(), request.reason()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static SupplierCreditNoteService.NoteContent content(SupplierCreditNoteWriteRequest request) {
        return new SupplierCreditNoteService.NoteContent(
                Objects.requireNonNull(request.kind(), "kind"),
                Objects.requireNonNull(request.supplierInvoiceId(), "supplierInvoiceId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                request.invoiceSeries(),
                request.invoiceNo(),
                Objects.requireNonNull(request.invoiceDate(), "invoiceDate"),
                request.description().strip(),
                request.lines().stream()
                        .map(line -> new SupplierCreditNoteService.LineInput(
                                Objects.requireNonNull(line.supplierInvoiceLineId(), "supplierInvoiceLineId"),
                                line.quantity(),
                                line.amount()))
                        .toList());
    }

    private static ResponseEntity<SupplierCreditNoteView> created(SupplierCreditNote note) {
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + note.requireId()))
                .eTag(ETags.of(note))
                .body(view(note, PriceVisibility.visible()));
    }

    private static ResponseEntity<SupplierCreditNoteView> withETag(SupplierCreditNote note) {
        return ResponseEntity.ok().eTag(ETags.of(note)).body(view(note, PriceVisibility.visible()));
    }

    private static @Nullable BigDecimal shown(@Nullable BigDecimal value, boolean price) {
        return price ? value : null;
    }

    private static SupplierCreditNoteSummaryView summary(SupplierCreditNote note, boolean price) {
        return new SupplierCreditNoteSummaryView(
                note.requireId(),
                note.getDocNo(),
                note.getDocDate(),
                note.getOrgUnitId(),
                note.getStatus(),
                note.getKind(),
                note.getSupplierInvoiceId(),
                note.getSupplierId(),
                note.getInvoiceSeries(),
                note.getInvoiceNo(),
                note.getInvoiceDate(),
                shown(note.getTotalAmount(), price),
                note.getReversalOfId(),
                note.getReversedById(),
                Objects.requireNonNull(note.getVersion(), "version"));
    }

    private static SupplierCreditNoteView view(SupplierCreditNote note, boolean price) {
        return new SupplierCreditNoteView(
                note.requireId(),
                note.getDocNo(),
                note.getDocDate(),
                note.getOrgUnitId(),
                note.getStatus(),
                note.getKind(),
                note.getSupplierInvoiceId(),
                note.getSupplierId(),
                note.getInvoiceSeries(),
                note.getInvoiceNo(),
                note.getInvoiceDate(),
                note.getDescription(),
                shown(note.getProvisionalAmount(), price),
                shown(note.getAmount(), price),
                shown(note.getVatAmount(), price),
                shown(note.getTotalAmount(), price),
                note.sortedLines().stream()
                        .map(line -> new SupplierCreditNoteLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getSupplierInvoiceLineId(),
                                line.getReceiptLineId(),
                                line.getItemId(),
                                line.getQuantity(),
                                shown(line.getAmount(), price),
                                line.getVatRate(),
                                shown(line.getVatAmount(), price),
                                shown(line.getProvisionalAmount(), price),
                                shown(line.getStockAdjustment(), price),
                                shown(line.getIssuedAdjustment(), price)))
                        .toList(),
                note.getWarnings(),
                note.getReversalOfId(),
                note.getReversedById(),
                Objects.requireNonNull(note.getVersion(), "version"));
    }

    /** {@code kind} và {@code supplierInvoiceId} không đổi được khi sửa. */
    public record SupplierCreditNoteWriteRequest(
            @NotNull SupplierCreditNoteKind kind,
            @NotNull UUID supplierInvoiceId,
            @NotNull LocalDate docDate,
            @Nullable @Size(max = 20) String invoiceSeries,
            @NotBlank @Size(max = 50) String invoiceNo,
            @NotNull LocalDate invoiceDate,
            @NotBlank @Size(max = 1000) String description,
            @NotEmpty @Size(max = 200) List<@NotNull @Valid SupplierCreditNoteLineRequest> lines) {}

    /** Trả hàng: {@code quantity} theo đơn vị cơ sở, {@code amount} trống thì theo đơn giá hóa đơn. Giảm giá: chỉ {@code amount}. */
    public record SupplierCreditNoteLineRequest(
            @NotNull UUID supplierInvoiceLineId,
            @Nullable BigDecimal quantity,
            @Nullable BigDecimal amount) {}

    public record SupplierCreditNoteCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    /** Ngày trống là hôm nay; lý do dài 10–500 ký tự, vào diễn giải của phiếu đảo. */
    public record SupplierCreditNoteReverseRequest(
            @Nullable LocalDate docDate,
            @NotBlank @Size(max = 500) String reason) {}

    public record SupplierCreditNoteApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record SupplierCreditNoteSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            SupplierCreditNoteKind kind,
            UUID supplierInvoiceId,
            UUID supplierId,
            @Nullable String invoiceSeries,
            String invoiceNo,
            LocalDate invoiceDate,
            @Nullable BigDecimal totalAmount,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}

    public record SupplierCreditNoteLineView(
            UUID id,
            int lineNo,
            UUID supplierInvoiceLineId,
            UUID receiptLineId,
            UUID itemId,
            @Nullable BigDecimal quantity,
            @Nullable BigDecimal amount,
            BigDecimal vatRate,
            @Nullable BigDecimal vatAmount,
            @Nullable BigDecimal provisionalAmount,
            @Nullable BigDecimal stockAdjustment,
            @Nullable BigDecimal issuedAdjustment) {}

    /** {@code warnings}: cảnh báo không chặn của bản chưa duyệt. */
    public record SupplierCreditNoteView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            SupplierCreditNoteKind kind,
            UUID supplierInvoiceId,
            UUID supplierId,
            @Nullable String invoiceSeries,
            String invoiceNo,
            LocalDate invoiceDate,
            String description,
            @Nullable BigDecimal provisionalAmount,
            @Nullable BigDecimal amount,
            @Nullable BigDecimal vatAmount,
            @Nullable BigDecimal totalAmount,
            List<SupplierCreditNoteLineView> lines,
            List<String> warnings,
            @Nullable UUID reversalOfId,
            @Nullable UUID reversedById,
            long version) {}
}
