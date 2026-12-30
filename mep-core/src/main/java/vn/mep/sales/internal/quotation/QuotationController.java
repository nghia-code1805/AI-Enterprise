package vn.mep.sales.internal.quotation;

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
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;
import vn.mep.sales.internal.pricelist.SalesLinePricing;

/** Báo giá ({@code /api/quotations}); quyền kiểm ở {@link QuotationService}. */
@RestController
@Profile("api")
@RequestMapping(QuotationController.BASE_PATH)
public class QuotationController {

    static final String BASE_PATH = "/api/quotations";

    private final QuotationService service;
    private final QuotationPrint print;

    QuotationController(QuotationService service, QuotationPrint print) {
        this.service = service;
        this.print = print;
    }

    @GetMapping
    public PageResult<QuotationSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(defaultValue = "false") boolean awaitingOrder,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new QuotationService.Filter(q, status, customerId, orgUnitId, awaitingOrder),
                        pageQuery.toPageable()))
                .map(QuotationController::summary);
    }

    @PostMapping
    public ResponseEntity<QuotationView> create(@Valid @RequestBody QuotationWriteRequest request) {
        Quotation created = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created));
    }

    @GetMapping("/{id}")
    public ResponseEntity<QuotationView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<QuotationView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody QuotationWriteRequest request) {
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
    public ResponseEntity<QuotationView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable QuotationCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<QuotationView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable QuotationApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<QuotationView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable QuotationCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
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

    private static QuotationService.QuotationContent content(QuotationWriteRequest request) {
        return new QuotationService.QuotationContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                Objects.requireNonNull(request.customerId(), "customerId"),
                request.validUntil(),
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

    private static ResponseEntity<QuotationView> withETag(Quotation quotation) {
        return ResponseEntity.ok().eTag(ETags.of(quotation)).body(view(quotation));
    }

    private static QuotationSummaryView summary(Quotation quotation) {
        return new QuotationSummaryView(
                quotation.requireId(),
                quotation.getDocNo(),
                quotation.getDocDate(),
                quotation.getOrgUnitId(),
                quotation.getStatus(),
                quotation.getCustomerId(),
                quotation.getValidUntil(),
                quotation.getDescription(),
                quotation.getTotalAmount(),
                quotation.getSalesOrderId(),
                Objects.requireNonNull(quotation.getVersion(), "version"));
    }

    private static QuotationView view(Quotation quotation) {
        return new QuotationView(
                quotation.requireId(),
                quotation.getDocNo(),
                quotation.getDocDate(),
                quotation.getOrgUnitId(),
                quotation.getStatus(),
                quotation.getCustomerId(),
                quotation.getValidUntil(),
                quotation.getDescription(),
                quotation.getAmount(),
                quotation.getVatAmount(),
                quotation.getTotalAmount(),
                quotation.getSalesOrderId(),
                quotation.sortedLines().stream()
                        .map(line -> new QuotationLineView(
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
                                line.getVatAmount()))
                        .toList(),
                Objects.requireNonNull(quotation.getVersion(), "version"));
    }

    public record QuotationWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID customerId,
            @Nullable LocalDate validUntil,
            @NotBlank @Size(max = 1000) String description,
            @NotNull @Size(max = 200) List<@NotNull @Valid QuotationLineRequest> lines) {}

    /** Đơn giá trống thì lấy từ bảng giá; chiết khấu là phần trăm, trống là 0. */
    public record QuotationLineRequest(
            @NotNull UUID itemId,
            @NotNull UUID uomId,
            @NotNull BigDecimal quantity,
            @Nullable BigDecimal unitPrice,
            @Nullable BigDecimal discountPercent) {}

    public record QuotationCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record QuotationApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record QuotationSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID customerId,
            @Nullable LocalDate validUntil,
            String description,
            BigDecimal totalAmount,
            @Nullable UUID salesOrderId,
            long version) {}

    public record QuotationLineView(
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
            BigDecimal vatAmount) {}

    public record QuotationView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID customerId,
            @Nullable LocalDate validUntil,
            String description,
            BigDecimal amount,
            BigDecimal vatAmount,
            BigDecimal totalAmount,
            @Nullable UUID salesOrderId,
            List<QuotationLineView> lines,
            long version) {}
}
