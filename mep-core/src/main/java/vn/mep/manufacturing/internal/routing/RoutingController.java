package vn.mep.manufacturing.internal.routing;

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
import vn.mep.manufacturing.internal.VersionStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Quy trình công đoạn ({@code /api/routings}); quyền kiểm ở {@link RoutingService}. */
@RestController
@Profile("api")
@RequestMapping(RoutingController.BASE_PATH)
public class RoutingController {

    static final String BASE_PATH = "/api/routings";

    private final RoutingService service;

    RoutingController(RoutingService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<RoutingSummaryView> list(
            @RequestParam(required = false) @Nullable UUID itemId,
            @RequestParam(required = false) @Nullable VersionStatus status,
            @SortableBy(
                            value = {"effectiveFrom", "versionNo", "createdAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(itemId, status, pageQuery.toPageable()))
                .map(RoutingController::summary);
    }

    /** Phiên bản hiệu lực của một mặt hàng ở một ngày. */
    @GetMapping("/effective")
    public ResponseEntity<RoutingView> effective(
            @RequestParam UUID itemId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return withETag(service.effective(itemId, date));
    }

    @GetMapping("/{id}")
    public ResponseEntity<RoutingView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<RoutingView> create(@Valid @RequestBody RoutingCreateRequest request) {
        return created(service.create(request.itemId(), content(request.effectiveFrom(), request.operations())));
    }

    /** Chép thành bản nháp mới của cùng mặt hàng. */
    @PostMapping("/{id}/copy")
    public ResponseEntity<RoutingView> copy(@PathVariable UUID id, @Valid @RequestBody RoutingCopyRequest request) {
        return created(service.copy(id, request.effectiveFrom()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<RoutingView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody RoutingUpdateRequest request) {
        return withETag(service.update(
                id, ETags.parseIfMatch(ifMatch), content(request.effectiveFrom(), request.operations())));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/activate")
    public ResponseEntity<RoutingView> activate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.activate(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/deactivate")
    public ResponseEntity<RoutingView> deactivate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.deactivate(id, ETags.parseIfMatch(ifMatch)));
    }

    private static RoutingService.Content content(LocalDate effectiveFrom, List<RoutingOperationRequest> operations) {
        return new RoutingService.Content(
                effectiveFrom,
                operations.stream()
                        .map(op -> new RoutingService.OperationInput(
                                op.name(), op.workCenterId(), op.machineHours(), op.laborHours(), op.pieceRate()))
                        .toList());
    }

    private static ResponseEntity<RoutingView> created(Routing routing) {
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + routing.requireId()))
                .eTag(ETags.of(routing))
                .body(view(routing));
    }

    private static ResponseEntity<RoutingView> withETag(Routing routing) {
        return ResponseEntity.ok().eTag(ETags.of(routing)).body(view(routing));
    }

    private static RoutingSummaryView summary(Routing routing) {
        return new RoutingSummaryView(
                routing.requireId(),
                routing.getItemId(),
                routing.getVersionNo(),
                routing.getEffectiveFrom(),
                routing.getStatus(),
                Objects.requireNonNull(routing.getVersion(), "version"));
    }

    private static RoutingView view(Routing routing) {
        return new RoutingView(
                routing.requireId(),
                routing.getItemId(),
                routing.getVersionNo(),
                routing.getEffectiveFrom(),
                routing.getStatus(),
                routing.sortedOperations().stream()
                        .map(op -> new RoutingOperationView(
                                op.requireId(),
                                op.getOpNo(),
                                op.getName(),
                                op.getWorkCenterId(),
                                op.getMachineHours(),
                                op.getLaborHours(),
                                op.getPieceRate()))
                        .toList(),
                Objects.requireNonNull(routing.getVersion(), "version"));
    }

    public record RoutingCreateRequest(
            @NotNull UUID itemId,
            @NotNull LocalDate effectiveFrom,
            @NotNull @Size(max = 100) List<@NotNull @Valid RoutingOperationRequest> operations) {}

    public record RoutingUpdateRequest(
            @NotNull LocalDate effectiveFrom,
            @NotNull @Size(max = 100) List<@NotNull @Valid RoutingOperationRequest> operations) {}

    public record RoutingCopyRequest(@NotNull LocalDate effectiveFrom) {}

    public record RoutingOperationRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull UUID workCenterId,
            @Digits(integer = 15, fraction = 4) @Nullable BigDecimal machineHours,
            @Digits(integer = 15, fraction = 4) @Nullable BigDecimal laborHours,
            @Digits(integer = 15, fraction = 4) @Nullable BigDecimal pieceRate) {}

    public record RoutingSummaryView(
            UUID id, UUID itemId, int versionNo, LocalDate effectiveFrom, VersionStatus status, long version) {}

    public record RoutingOperationView(
            UUID id,
            int opNo,
            String name,
            UUID workCenterId,
            BigDecimal machineHours,
            BigDecimal laborHours,
            BigDecimal pieceRate) {}

    public record RoutingView(
            UUID id,
            UUID itemId,
            int versionNo,
            LocalDate effectiveFrom,
            VersionStatus status,
            List<RoutingOperationView> operations,
            long version) {}
}
