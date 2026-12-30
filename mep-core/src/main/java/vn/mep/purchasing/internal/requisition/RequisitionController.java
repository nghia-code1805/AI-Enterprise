package vn.mep.purchasing.internal.requisition;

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
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Đề nghị mua ({@code /api/requisitions}); quyền kiểm ở {@link RequisitionService}. */
@RestController
@Profile("api")
@RequestMapping(RequisitionController.BASE_PATH)
public class RequisitionController {

    static final String BASE_PATH = "/api/requisitions";

    private final RequisitionService service;

    RequisitionController(RequisitionService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<RequisitionSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(defaultValue = "false") boolean awaitingOrder,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(
                        from,
                        to,
                        new RequisitionService.Filter(q, status, orgUnitId, awaitingOrder),
                        pageQuery.toPageable()))
                .map(RequisitionController::summary);
    }

    @PostMapping
    public ResponseEntity<RequisitionView> create(@Valid @RequestBody RequisitionWriteRequest request) {
        Requisition requisition = service.create(content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + requisition.requireId()))
                .eTag(ETags.of(requisition))
                .body(view(requisition));
    }

    @GetMapping("/{id}")
    public ResponseEntity<RequisitionView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<RequisitionView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody RequisitionWriteRequest request) {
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
    public ResponseEntity<RequisitionView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable RequisitionCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<RequisitionView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable RequisitionApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<RequisitionView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable RequisitionCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static RequisitionService.RequisitionContent content(RequisitionWriteRequest request) {
        return new RequisitionService.RequisitionContent(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                request.description().strip(),
                request.lines().stream()
                        .map(line -> new RequisitionService.LineInput(
                                Objects.requireNonNull(line.itemId(), "itemId"),
                                Objects.requireNonNull(line.uomId(), "uomId"),
                                Objects.requireNonNull(line.quantity(), "quantity"),
                                line.needDate(),
                                line.note()))
                        .toList());
    }

    private static ResponseEntity<RequisitionView> withETag(Requisition requisition) {
        return ResponseEntity.ok().eTag(ETags.of(requisition)).body(view(requisition));
    }

    private static RequisitionSummaryView summary(Requisition requisition) {
        return new RequisitionSummaryView(
                requisition.requireId(),
                requisition.getDocNo(),
                requisition.getDocDate(),
                requisition.getOrgUnitId(),
                requisition.getStatus(),
                requisition.getDescription(),
                requisition.getPurchaseOrderId(),
                Objects.requireNonNull(requisition.getVersion(), "version"));
    }

    private static RequisitionView view(Requisition requisition) {
        return new RequisitionView(
                requisition.requireId(),
                requisition.getDocNo(),
                requisition.getDocDate(),
                requisition.getOrgUnitId(),
                requisition.getStatus(),
                requisition.getDescription(),
                requisition.sortedLines().stream()
                        .map(line -> new RequisitionLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getItemId(),
                                line.getUomId(),
                                line.getQuantity(),
                                line.getNeedDate(),
                                line.getNote()))
                        .toList(),
                requisition.getPurchaseOrderId(),
                Objects.requireNonNull(requisition.getVersion(), "version"));
    }

    public record RequisitionWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotBlank @Size(max = 1000) String description,
            @NotNull @Size(max = 200) List<@NotNull @Valid RequisitionLineRequest> lines) {}

    public record RequisitionLineRequest(
            @NotNull UUID itemId,
            @NotNull UUID uomId,
            @NotNull BigDecimal quantity,
            @Nullable LocalDate needDate,
            @Nullable @Size(max = 500) String note) {}

    public record RequisitionCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record RequisitionApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record RequisitionSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            String description,
            @Nullable UUID purchaseOrderId,
            long version) {}

    public record RequisitionLineView(
            UUID id,
            int lineNo,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            @Nullable LocalDate needDate,
            @Nullable String note) {}

    public record RequisitionView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            String description,
            List<RequisitionLineView> lines,
            @Nullable UUID purchaseOrderId,
            long version) {}
}
