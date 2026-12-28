package vn.mep.masterdata.internal.warehouse;

import jakarta.validation.Valid;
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
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Kho ({@code /api/warehouses}, ADR 0028). Quyền kiểm ở {@link WarehouseService}; sửa cần {@code If-Match}. */
@RestController
@Profile("api")
@RequestMapping("/api/warehouses")
public class WarehouseController {

    private static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._-]*$";

    private final WarehouseService service;

    WarehouseController(WarehouseService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<WarehouseView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable MasterStatus status,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(q, status, pageQuery.toPageable())).map(WarehouseController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<WarehouseView> get(@PathVariable UUID id) {
        Warehouse warehouse = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(warehouse)).body(view(warehouse));
    }

    @PostMapping
    public ResponseEntity<WarehouseView> create(@Valid @RequestBody WarehouseCreateRequest request) {
        Warehouse warehouse = service.create(
                request.code(),
                request.name().strip(),
                request.warehouseType(),
                request.orgUnitId(),
                blankToNull(request.address()));
        return ResponseEntity.created(URI.create("/api/warehouses/" + warehouse.requireId()))
                .eTag(ETags.of(warehouse))
                .body(view(warehouse));
    }

    @PutMapping("/{id}")
    public ResponseEntity<WarehouseView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody WarehouseUpdateRequest request) {
        Warehouse warehouse = service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name().strip(),
                request.orgUnitId(),
                blankToNull(request.address()),
                request.status());
        return ResponseEntity.ok().eTag(ETags.of(warehouse)).body(view(warehouse));
    }

    private static WarehouseView view(Warehouse warehouse) {
        return new WarehouseView(
                warehouse.requireId(),
                warehouse.getCode(),
                warehouse.getName(),
                warehouse.getWarehouseType(),
                warehouse.getOrgUnitId(),
                warehouse.getAddress(),
                warehouse.getStatus());
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record WarehouseCreateRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String name,
            @NotNull WarehouseType warehouseType,
            @NotNull UUID orgUnitId,
            @Nullable @Size(max = 500) String address) {}

    /** Thay nguyên tên, đơn vị sở hữu, địa chỉ và trạng thái (mã và loại kho không đổi). */
    public record WarehouseUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull UUID orgUnitId,
            @Nullable @Size(max = 500) String address,
            @NotNull MasterStatus status) {}

    public record WarehouseView(
            UUID id,
            String code,
            String name,
            WarehouseType warehouseType,
            UUID orgUnitId,
            @Nullable String address,
            MasterStatus status) {}
}
