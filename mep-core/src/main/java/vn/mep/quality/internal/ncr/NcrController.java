package vn.mep.quality.internal.ncr;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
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

/** API phiếu xử lý hàng không phù hợp ({@code /api/ncrs}). */
@RestController
@Profile("api")
@RequestMapping(NcrController.BASE_PATH)
public class NcrController {

    static final String BASE_PATH = "/api/ncrs";

    private final NcrService service;

    NcrController(NcrService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<NcrView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID inspectionId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, status, inspectionId, pageQuery.toPageable()))
                .map(NcrController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<NcrView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<NcrView> create(@Valid @RequestBody NcrWriteRequest request) {
        Ncr ncr = service.create(input(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + ncr.requireId()))
                .eTag(ETags.of(ncr))
                .body(view(ncr));
    }

    @PutMapping("/{id}")
    public ResponseEntity<NcrView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody NcrWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), input(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<NcrView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable NcrCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<NcrView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable NcrApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<NcrView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable NcrCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static NcrService.NcrInput input(NcrWriteRequest request) {
        String cause = request.cause();
        return new NcrService.NcrInput(
                request.orgUnitId(),
                request.docDate(),
                request.inspectionId(),
                request.itemId(),
                request.uomId(),
                request.quantity(),
                request.defect().strip(),
                cause == null || cause.isBlank() ? null : cause.strip(),
                request.disposition());
    }

    private static ResponseEntity<NcrView> withETag(Ncr ncr) {
        return ResponseEntity.ok().eTag(ETags.of(ncr)).body(view(ncr));
    }

    private static NcrView view(Ncr ncr) {
        return new NcrView(
                ncr.requireId(),
                ncr.getDocNo(),
                ncr.getDocDate(),
                ncr.getOrgUnitId(),
                ncr.getStatus(),
                ncr.getInspectionId(),
                ncr.getItemId(),
                ncr.getUomId(),
                ncr.getQuantity(),
                ncr.getDefect(),
                ncr.getCause(),
                ncr.getDisposition(),
                Objects.requireNonNull(ncr.getVersion(), "version"));
    }

    /** Có {@code inspectionId} thì bỏ trống được {@code itemId}, {@code uomId}; {@code cause} bắt buộc lúc trình. */
    public record NcrWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @Nullable UUID inspectionId,
            @Nullable UUID itemId,
            @Nullable UUID uomId,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal quantity,
            @NotBlank @Size(max = 1000) String defect,
            @Nullable @Size(max = 1000) String cause,
            @NotNull Disposition disposition) {}

    public record NcrCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record NcrApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record NcrView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            @Nullable UUID inspectionId,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            String defect,
            @Nullable String cause,
            Disposition disposition,
            long version) {}
}
