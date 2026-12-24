package vn.mep.manufacturing.internal.planning;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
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
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Dự báo nhu cầu ({@code /api/demand-forecasts}); {@code from}, {@code to} lọc theo ngày đầu tháng; quyền kiểm ở {@link DemandForecastService}. */
@RestController
@Profile("api")
@RequestMapping(DemandForecastController.BASE_PATH)
public class DemandForecastController {

    static final String BASE_PATH = "/api/demand-forecasts";

    private final DemandForecastService service;

    DemandForecastController(DemandForecastService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<DemandForecastView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @SortableBy(
                            value = {"month", "createdAt"},
                            defaultSort = "month,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(from, to, pageQuery.toPageable())).map(DemandForecastController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<DemandForecastView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<DemandForecastView> create(@Valid @RequestBody DemandForecastCreateRequest request) {
        DemandForecast created = service.create(request.itemId(), request.month(), request.quantity());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<DemandForecastView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody DemandForecastUpdateRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), request.quantity()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<DemandForecastView> withETag(DemandForecast entity) {
        return ResponseEntity.ok().eTag(ETags.of(entity)).body(view(entity));
    }

    private static DemandForecastView view(DemandForecast entity) {
        return new DemandForecastView(
                entity.requireId(),
                entity.getItemId(),
                entity.getMonth(),
                entity.getQuantity(),
                Objects.requireNonNull(entity.getVersion(), "version"));
    }

    /** @param month ngày đầu tháng */
    public record DemandForecastCreateRequest(
            @NotNull UUID itemId,
            @NotNull LocalDate month,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal quantity) {}

    public record DemandForecastUpdateRequest(
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal quantity) {}

    public record DemandForecastView(UUID id, UUID itemId, LocalDate month, BigDecimal quantity, long version) {}
}
