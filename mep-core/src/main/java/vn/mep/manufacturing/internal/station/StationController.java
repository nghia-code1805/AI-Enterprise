package vn.mep.manufacturing.internal.station;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Trạm xưởng ({@code /api/stations}); quyền kiểm ở {@link StationService}. */
@RestController
@Profile("api")
@RequestMapping("/api/stations")
public class StationController {

    static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._/-]*$";

    private final StationService service;

    StationController(StationService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<StationView> list(
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(pageQuery.toPageable())).map(StationController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<StationView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<StationView> create(@Valid @RequestBody StationCreateRequest request) {
        Station created =
                service.create(request.code(), request.name().strip(), request.workCenterId(), request.userId());
        return ResponseEntity.created(URI.create("/api/stations/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<StationView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody StationUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                new Station.Values(
                        request.name().strip(), request.workCenterId(), request.userId(), request.status())));
    }

    private static ResponseEntity<StationView> withETag(Station station) {
        return ResponseEntity.ok().eTag(ETags.of(station)).body(view(station));
    }

    private static StationView view(Station station) {
        return new StationView(
                station.requireId(),
                station.getCode(),
                station.getName(),
                station.getWorkCenterId(),
                station.getUserId(),
                station.getStatus(),
                Objects.requireNonNull(station.getVersion(), "version"));
    }

    /** {@code userId} là tài khoản đăng nhập của trạm. */
    public record StationCreateRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String name,
            @NotNull UUID workCenterId,
            @NotNull UUID userId) {}

    public record StationUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull UUID workCenterId,
            @NotNull UUID userId,
            @NotNull StationStatus status) {}

    public record StationView(
            UUID id, String code, String name, UUID workCenterId, UUID userId, StationStatus status, long version) {}
}
