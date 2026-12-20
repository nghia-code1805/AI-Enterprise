package vn.mep.masterdata.internal.currency;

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
import org.springframework.web.bind.annotation.RestController;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Ngoại tệ ({@code /api/currencies}, ADR 0041). Quyền kiểm ở {@link CurrencyService}; sửa cần {@code If-Match}. */
@RestController
@Profile("api")
@RequestMapping("/api/currencies")
public class CurrencyController {

    private final CurrencyService service;

    CurrencyController(CurrencyService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<CurrencyView> list(
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(pageQuery.toPageable())).map(CurrencyController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<CurrencyView> get(@PathVariable UUID id) {
        Currency currency = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(currency)).body(view(currency));
    }

    @PostMapping
    public ResponseEntity<CurrencyView> create(@Valid @RequestBody CurrencyCreateRequest request) {
        Currency currency = service.create(request.code(), request.name().strip(), request.minorUnits());
        return ResponseEntity.created(URI.create("/api/currencies/" + currency.requireId()))
                .eTag(ETags.of(currency))
                .body(view(currency));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CurrencyView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody CurrencyUpdateRequest request) {
        Currency currency =
                service.update(id, ETags.parseIfMatch(ifMatch), request.name().strip(), request.status());
        return ResponseEntity.ok().eTag(ETags.of(currency)).body(view(currency));
    }

    private static CurrencyView view(Currency currency) {
        return new CurrencyView(
                currency.requireId(),
                currency.getCode(),
                currency.getName(),
                currency.getMinorUnits(),
                currency.getStatus());
    }

    /** Mã ISO 4217 viết hoa, ba chữ cái; VND là đồng tiền ghi sổ nên không thêm được. */
    public record CurrencyCreateRequest(
            @NotBlank
            @Pattern(
                    regexp = "^(?!VND$)[A-Z]{3}$",
                    message = "phải là mã ISO 4217 viết hoa gồm ba chữ cái, không phải VND")
            String code,

            @NotBlank @Size(max = 100) String name,
            @NotNull @Min(0) @Max(3) Integer minorUnits) {}

    public record CurrencyUpdateRequest(
            @NotBlank @Size(max = 100) String name, @NotNull MasterStatus status) {}

    public record CurrencyView(UUID id, String code, String name, int minorUnits, MasterStatus status) {}
}
