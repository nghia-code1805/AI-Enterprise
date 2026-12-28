package vn.mep.masterdata.internal.uom;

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

/** Đơn vị tính ({@code /api/uoms}, ADR 0028). Quyền kiểm ở {@link UomService}; sửa cần {@code If-Match}. */
@RestController
@Profile("api")
@RequestMapping("/api/uoms")
public class UomController {

    private static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9._/-]*$";

    private final UomService service;

    UomController(UomService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<UomView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable MasterStatus status,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(q, status, pageQuery.toPageable())).map(UomController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<UomView> get(@PathVariable UUID id) {
        Uom uom = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(uom)).body(view(uom));
    }

    @PostMapping
    public ResponseEntity<UomView> create(@Valid @RequestBody UomCreateRequest request) {
        Uom uom = service.create(request.code(), request.name().strip(), request.decimals());
        return ResponseEntity.created(URI.create("/api/uoms/" + uom.requireId()))
                .eTag(ETags.of(uom))
                .body(view(uom));
    }

    @PutMapping("/{id}")
    public ResponseEntity<UomView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody UomUpdateRequest request) {
        Uom uom = service.update(
                id, ETags.parseIfMatch(ifMatch), request.name().strip(), request.decimals(), request.status());
        return ResponseEntity.ok().eTag(ETags.of(uom)).body(view(uom));
    }

    private static UomView view(Uom uom) {
        return new UomView(uom.requireId(), uom.getCode(), uom.getName(), uom.getDecimals(), uom.getStatus());
    }

    public record UomCreateRequest(
            @NotBlank @Size(max = 20) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 100) String name,
            @NotNull @Min(0) @Max(4) Integer decimals) {}

    public record UomUpdateRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull @Min(0) @Max(4) Integer decimals,
            @NotNull MasterStatus status) {}

    public record UomView(UUID id, String code, String name, int decimals, MasterStatus status) {}
}
