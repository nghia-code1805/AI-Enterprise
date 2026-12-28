package vn.mep.masterdata.internal.warehouse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Vị trí trong kho ({@code /api/locations}, ADR 0028). Quyền kiểm ở {@link LocationService}; sửa cần {@code If-Match}. */
@RestController
@Profile("api")
@RequestMapping("/api/locations")
public class LocationController {

    private static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._-]*$";

    private final LocationService service;

    LocationController(LocationService service) {
        this.service = service;
    }

    /** Danh sách vị trí; {@code warehouseId} lọc theo một kho. */
    @GetMapping
    public PageResult<LocationView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable MasterStatus status,
            @RequestParam(name = "warehouseId", required = false) @Nullable UUID warehouseId,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(q, warehouseId, status, pageQuery.toPageable()))
                .map(LocationController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<LocationView> get(@PathVariable UUID id) {
        Location location = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(location)).body(view(location));
    }

    @PostMapping
    public ResponseEntity<LocationView> create(@Valid @RequestBody LocationCreateRequest request) {
        Location location = service.create(
                request.warehouseId(),
                request.code(),
                request.name().strip(),
                request.locationType(),
                request.parentId(),
                request.pickOrder());
        return ResponseEntity.created(URI.create("/api/locations/" + location.requireId()))
                .eTag(ETags.of(location))
                .body(view(location));
    }

    @PutMapping("/{id}")
    public ResponseEntity<LocationView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody LocationUpdateRequest request) {
        Location location = service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name().strip(),
                request.parentId(),
                request.status(),
                request.pickOrder());
        return ResponseEntity.ok().eTag(ETags.of(location)).body(view(location));
    }

    private static LocationView view(Location location) {
        return new LocationView(
                location.requireId(),
                location.getWarehouseId(),
                location.getCode(),
                location.getName(),
                location.getLocationType(),
                location.getParentId(),
                location.getStatus(),
                location.getPickOrder());
    }

    public record LocationCreateRequest(
            @NotNull UUID warehouseId,

            @NotBlank @Size(max = 50) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String name,
            @NotNull LocationType locationType,
            @Nullable UUID parentId,
            @Nullable @Min(0) @Max(1_000_000) Integer pickOrder) {}

    /** Thay nguyên tên, vị trí cha, trạng thái và thứ tự đi lấy hàng (mã, kho và loại không đổi). */
    public record LocationUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @Nullable UUID parentId,
            @NotNull MasterStatus status,
            @Nullable @Min(0) @Max(1_000_000) Integer pickOrder) {}

    public record LocationView(
            UUID id,
            UUID warehouseId,
            String code,
            String name,
            LocationType locationType,
            @Nullable UUID parentId,
            MasterStatus status,
            @Nullable Integer pickOrder) {}
}
