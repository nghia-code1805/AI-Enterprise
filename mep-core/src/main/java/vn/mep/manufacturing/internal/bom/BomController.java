package vn.mep.manufacturing.internal.bom;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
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
import vn.mep.manufacturing.internal.VersionStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Định mức vật tư ({@code /api/boms}); quyền kiểm ở {@link BomService}. */
@RestController
@Profile("api")
@RequestMapping(BomController.BASE_PATH)
public class BomController {

    static final String BASE_PATH = "/api/boms";

    private final BomService service;

    BomController(BomService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<BomSummaryView> list(
            @RequestParam(required = false) @Nullable UUID itemId,
            @RequestParam(required = false) @Nullable VersionStatus status,
            @SortableBy(
                            value = {"effectiveFrom", "versionNo", "createdAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(itemId, status, pageQuery.toPageable()))
                .map(BomController::summary);
    }

    /** Phiên bản hiệu lực của một mặt hàng ở một ngày. */
    @GetMapping("/effective")
    public ResponseEntity<BomView> effective(
            @RequestParam UUID itemId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return withETag(service.effective(itemId, date));
    }

    @GetMapping("/{id}")
    public ResponseEntity<BomView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<BomView> create(@Valid @RequestBody BomCreateRequest request) {
        return created(service.create(
                request.itemId(), content(request.effectiveFrom(), request.outputQuantity(), request.lines())));
    }

    /** Chép thành bản nháp mới của cùng mặt hàng. */
    @PostMapping("/{id}/copy")
    public ResponseEntity<BomView> copy(@PathVariable UUID id, @Valid @RequestBody BomCopyRequest request) {
        return created(service.copy(id, request.effectiveFrom()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<BomView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody BomUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                content(request.effectiveFrom(), request.outputQuantity(), request.lines())));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/activate")
    public ResponseEntity<BomView> activate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.activate(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/deactivate")
    public ResponseEntity<BomView> deactivate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.deactivate(id, ETags.parseIfMatch(ifMatch)));
    }

    private static BomService.Content content(
            LocalDate effectiveFrom, BigDecimal outputQuantity, List<BomLineRequest> lines) {
        return new BomService.Content(
                effectiveFrom,
                outputQuantity,
                lines.stream()
                        .map(line -> new BomService.LineInput(
                                line.kind(),
                                line.itemId(),
                                line.uomId(),
                                line.quantity(),
                                line.scrapPercent(),
                                line.estimatedUnitValue()))
                        .toList());
    }

    private static ResponseEntity<BomView> created(Bom bom) {
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + bom.requireId()))
                .eTag(ETags.of(bom))
                .body(view(bom));
    }

    private static ResponseEntity<BomView> withETag(Bom bom) {
        return ResponseEntity.ok().eTag(ETags.of(bom)).body(view(bom));
    }

    private static BomSummaryView summary(Bom bom) {
        return new BomSummaryView(
                bom.requireId(),
                bom.getItemId(),
                bom.getVersionNo(),
                bom.getEffectiveFrom(),
                bom.getStatus(),
                bom.getOutputQuantity(),
                Objects.requireNonNull(bom.getVersion(), "version"));
    }

    private static BomView view(Bom bom) {
        return new BomView(
                bom.requireId(),
                bom.getItemId(),
                bom.getVersionNo(),
                bom.getEffectiveFrom(),
                bom.getStatus(),
                bom.getOutputQuantity(),
                bom.sortedLines().stream()
                        .map(line -> new BomLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getKind(),
                                line.getItemId(),
                                line.getUomId(),
                                line.getQuantity(),
                                line.getBaseQuantity(),
                                line.getScrapPercent(),
                                line.getEstimatedUnitValue()))
                        .toList(),
                Objects.requireNonNull(bom.getVersion(), "version"));
    }

    public record BomCreateRequest(
            @NotNull UUID itemId,
            @NotNull LocalDate effectiveFrom,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal outputQuantity,
            @NotNull @Size(max = 500) List<@NotNull @Valid BomLineRequest> lines) {}

    public record BomUpdateRequest(
            @NotNull LocalDate effectiveFrom,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal outputQuantity,
            @NotNull @Size(max = 500) List<@NotNull @Valid BomLineRequest> lines) {}

    public record BomCopyRequest(@NotNull LocalDate effectiveFrom) {}

    public record BomLineRequest(
            @NotNull BomLineKind kind,
            @NotNull UUID itemId,
            @NotNull UUID uomId,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal quantity,
            @Nullable BigDecimal scrapPercent,
            @Digits(integer = 15, fraction = 4) @Nullable BigDecimal estimatedUnitValue) {}

    public record BomSummaryView(
            UUID id,
            UUID itemId,
            int versionNo,
            LocalDate effectiveFrom,
            VersionStatus status,
            BigDecimal outputQuantity,
            long version) {}

    public record BomLineView(
            UUID id,
            int lineNo,
            BomLineKind kind,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            BigDecimal scrapPercent,
            @Nullable BigDecimal estimatedUnitValue) {}

    public record BomView(
            UUID id,
            UUID itemId,
            int versionNo,
            LocalDate effectiveFrom,
            VersionStatus status,
            BigDecimal outputQuantity,
            List<BomLineView> lines,
            long version) {}
}
