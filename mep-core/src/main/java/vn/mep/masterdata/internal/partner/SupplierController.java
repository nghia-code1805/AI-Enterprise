package vn.mep.masterdata.internal.partner;

import static vn.mep.masterdata.internal.partner.PartnerFields.CODE_PATTERN;
import static vn.mep.masterdata.internal.partner.PartnerFields.TAX_CODE_MESSAGE;
import static vn.mep.masterdata.internal.partner.PartnerFields.TAX_CODE_PATTERN;
import static vn.mep.masterdata.internal.partner.PartnerFields.blankToNull;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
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
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Nhà cung cấp ({@code /api/suppliers}, ADR 0028). Quyền kiểm ở {@link SupplierService}; sửa, duyệt, ngừng dùng và dùng lại cần
 * {@code If-Match}. {@code GET ?status=DRAFT} là hàng chờ duyệt.
 */
@RestController
@Profile("api")
@RequestMapping("/api/suppliers")
public class SupplierController {

    private final SupplierService service;

    SupplierController(SupplierService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<SupplierView> list(
            @RequestParam(required = false) @Nullable String q,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery,
            @RequestParam(required = false) @Nullable PartnerStatus status) {
        return PageResult.of(service.page(q, status, pageQuery.toPageable())).map(SupplierController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<SupplierView> get(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping
    public ResponseEntity<SupplierView> create(@Valid @RequestBody SupplierCreateRequest request) {
        Supplier supplier = service.create(
                request.code(),
                request.name().strip(),
                blankToNull(request.taxCode()),
                blankToNull(request.address()),
                request.paymentTermDays(),
                request.rating());
        return ResponseEntity.created(URI.create("/api/suppliers/" + supplier.requireId()))
                .eTag(ETags.of(supplier))
                .body(view(supplier));
    }

    @PutMapping("/{id}")
    public ResponseEntity<SupplierView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody SupplierUpdateRequest request) {
        return ok(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name().strip(),
                blankToNull(request.taxCode()),
                blankToNull(request.address()),
                request.paymentTermDays(),
                request.rating()));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<SupplierView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.cancel(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<SupplierView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.approve(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/deactivate")
    public ResponseEntity<SupplierView> deactivate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.deactivate(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/reactivate")
    public ResponseEntity<SupplierView> reactivate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.reactivate(id, ETags.parseIfMatch(ifMatch)));
    }

    private static ResponseEntity<SupplierView> ok(Supplier supplier) {
        return ResponseEntity.ok().eTag(ETags.of(supplier)).body(view(supplier));
    }

    private static SupplierView view(Supplier supplier) {
        return new SupplierView(
                supplier.requireId(),
                supplier.getCode(),
                supplier.getName(),
                supplier.getTaxCode(),
                supplier.getAddress(),
                supplier.getPaymentTermDays(),
                supplier.getRating(),
                supplier.getStatus(),
                supplier.getApprovedBy(),
                supplier.getApprovedAt(),
                supplier.getCreatedBy(),
                supplier.getUpdatedBy());
    }

    public record SupplierCreateRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String name,

            @Nullable @Pattern(regexp = TAX_CODE_PATTERN, message = TAX_CODE_MESSAGE)
            String taxCode,

            @Nullable @Size(max = 500) String address,
            @NotNull @Min(0) @Max(365) Integer paymentTermDays,
            @Nullable @Min(1) @Max(5) Integer rating) {}

    /** Thay nguyên các trường sửa được (mã không đổi); trạng thái đổi qua {@code approve}, {@code deactivate}, {@code reactivate}. */
    public record SupplierUpdateRequest(
            @NotBlank @Size(max = 200) String name,

            @Nullable @Pattern(regexp = TAX_CODE_PATTERN, message = TAX_CODE_MESSAGE)
            String taxCode,

            @Nullable @Size(max = 500) String address,
            @NotNull @Min(0) @Max(365) Integer paymentTermDays,
            @Nullable @Min(1) @Max(5) Integer rating) {}

    public record SupplierView(
            UUID id,
            String code,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays,
            @Nullable Integer rating,
            PartnerStatus status,
            @Nullable UUID approvedBy,
            @Nullable Instant approvedAt,
            @Nullable UUID createdBy,
            @Nullable UUID updatedBy) {}
}
