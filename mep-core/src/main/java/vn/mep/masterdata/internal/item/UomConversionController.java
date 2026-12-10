package vn.mep.masterdata.internal.item;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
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
import org.springframework.web.bind.annotation.RestController;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Quy đổi đơn vị tính của một mặt hàng ({@code /api/items/{itemId}/uom-conversions}, ADR 0028). Quyền kiểm ở
 * {@link UomConversionService}; hệ số chỉ nhận lúc tạo, {@code PUT} chỉ đổi trạng thái và cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/items/{itemId}/uom-conversions")
public class UomConversionController {

    private final UomConversionService service;

    UomConversionController(UomConversionService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<UomConversionView> list(
            @PathVariable UUID itemId,
            @SortableBy(
                            value = {"createdAt"},
                            defaultSort = "createdAt,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(itemId, pageQuery.toPageable())).map(UomConversionController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<UomConversionView> get(@PathVariable UUID itemId, @PathVariable UUID id) {
        UomConversion conversion = service.get(itemId, id);
        return ResponseEntity.ok().eTag(ETags.of(conversion)).body(view(conversion));
    }

    @PostMapping
    public ResponseEntity<UomConversionView> create(
            @PathVariable UUID itemId, @Valid @RequestBody UomConversionCreateRequest request) {
        UomConversion conversion = service.create(itemId, request.uomId(), request.factor());
        return ResponseEntity.created(URI.create("/api/items/" + itemId + "/uom-conversions/" + conversion.requireId()))
                .eTag(ETags.of(conversion))
                .body(view(conversion));
    }

    @PutMapping("/{id}")
    public ResponseEntity<UomConversionView> update(
            @PathVariable UUID itemId,
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody UomConversionUpdateRequest request) {
        UomConversion conversion = service.update(itemId, id, ETags.parseIfMatch(ifMatch), request.status());
        return ResponseEntity.ok().eTag(ETags.of(conversion)).body(view(conversion));
    }

    private static UomConversionView view(UomConversion conversion) {
        return new UomConversionView(
                conversion.requireId(),
                conversion.getItemId(),
                conversion.getUomId(),
                conversion.getFactor(),
                conversion.getStatus());
    }

    public record UomConversionCreateRequest(
            @NotNull UUID uomId,

            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 13, fraction = 6)
            BigDecimal factor) {}

    public record UomConversionUpdateRequest(@NotNull MasterStatus status) {}

    public record UomConversionView(UUID id, UUID itemId, UUID uomId, BigDecimal factor, MasterStatus status) {}
}
