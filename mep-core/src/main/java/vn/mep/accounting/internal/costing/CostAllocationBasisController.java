package vn.mep.accounting.internal.costing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;

/** Tiêu thức chia chi phí của từng đơn vị ({@code /api/cost-allocation-bases}). Quyền kiểm ở {@link CostAllocationBasisService}. */
@RestController
@Profile("api")
@RequestMapping(CostAllocationBasisController.BASE_PATH)
public class CostAllocationBasisController {

    static final String BASE_PATH = "/api/cost-allocation-bases";

    private final CostAllocationBasisService service;

    CostAllocationBasisController(CostAllocationBasisService service) {
        this.service = service;
    }

    /** Mọi tiêu thức đã đặt; đơn vị không có trong danh sách thì chia theo giờ công. Tối đa hai dòng mỗi đơn vị nên không phân trang. */
    @GetMapping
    public List<CostAllocationBasisView> list() {
        return service.list().stream().map(CostAllocationBasisController::view).toList();
    }

    @PostMapping
    public ResponseEntity<CostAllocationBasisView> create(
            @Valid @RequestBody CostAllocationBasisCreateRequest request) {
        CostAllocationBasis basis = service.create(
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                Objects.requireNonNull(request.element(), "element"),
                Objects.requireNonNull(request.basis(), "basis"));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + basis.requireId()))
                .eTag(ETags.of(basis))
                .body(view(basis));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CostAllocationBasisView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody CostAllocationBasisUpdateRequest request) {
        CostAllocationBasis basis =
                service.update(id, ETags.parseIfMatch(ifMatch), Objects.requireNonNull(request.basis(), "basis"));
        return ResponseEntity.ok().eTag(ETags.of(basis)).body(view(basis));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    private static CostAllocationBasisView view(CostAllocationBasis basis) {
        return new CostAllocationBasisView(
                basis.requireId(),
                basis.getOrgUnitId(),
                basis.getElement(),
                basis.getBasis(),
                Objects.requireNonNull(basis.getVersion(), "version"));
    }

    public record CostAllocationBasisCreateRequest(
            @NotNull UUID orgUnitId,
            @NotNull CostElement element,
            @NotNull AllocationBasis basis) {}

    public record CostAllocationBasisUpdateRequest(@NotNull AllocationBasis basis) {}

    /** {@code version} là {@code ETag} dùng cho sửa và xóa. */
    public record CostAllocationBasisView(
            UUID id, UUID orgUnitId, CostElement element, AllocationBasis basis, long version) {}
}
