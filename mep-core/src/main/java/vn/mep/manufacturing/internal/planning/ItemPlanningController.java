package vn.mep.manufacturing.internal.planning;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Thông số hoạch định ({@code /api/item-plannings}); quyền kiểm ở {@link ItemPlanningService}. */
@RestController
@Profile("api")
@RequestMapping(ItemPlanningController.BASE_PATH)
public class ItemPlanningController {

    static final String BASE_PATH = "/api/item-plannings";

    private final ItemPlanningService service;

    ItemPlanningController(ItemPlanningService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<ItemPlanningView> list(
            @RequestParam(required = false) @Nullable UUID itemId,
            @SortableBy(
                            value = {"createdAt", "leadTimeDays"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(itemId, pageQuery.toPageable())).map(ItemPlanningController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ItemPlanningView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<ItemPlanningView> create(@Valid @RequestBody ItemPlanningCreateRequest request) {
        ItemPlanning created = service.create(
                request.itemId(),
                new ItemPlanning.Content(
                        request.procurement(), request.leadTimeDays(), request.safetyStock(), request.lotMultiple()));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ItemPlanningView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ItemPlanningUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                new ItemPlanning.Content(
                        request.procurement(), request.leadTimeDays(), request.safetyStock(), request.lotMultiple())));
    }

    private static ResponseEntity<ItemPlanningView> withETag(ItemPlanning planning) {
        return ResponseEntity.ok().eTag(ETags.of(planning)).body(view(planning));
    }

    private static ItemPlanningView view(ItemPlanning planning) {
        return new ItemPlanningView(
                planning.requireId(),
                planning.getItemId(),
                planning.getProcurement(),
                planning.getLeadTimeDays(),
                planning.getSafetyStock(),
                planning.getLotMultiple(),
                Objects.requireNonNull(planning.getVersion(), "version"));
    }

    public record ItemPlanningCreateRequest(
            @NotNull UUID itemId,
            @NotNull ProcurementType procurement,
            @NotNull Integer leadTimeDays,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal safetyStock,
            @Digits(integer = 15, fraction = 4) @Nullable BigDecimal lotMultiple) {}

    public record ItemPlanningUpdateRequest(
            @NotNull ProcurementType procurement,
            @NotNull Integer leadTimeDays,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal safetyStock,
            @Digits(integer = 15, fraction = 4) @Nullable BigDecimal lotMultiple) {}

    public record ItemPlanningView(
            UUID id,
            UUID itemId,
            ProcurementType procurement,
            int leadTimeDays,
            BigDecimal safetyStock,
            @Nullable BigDecimal lotMultiple,
            long version) {}
}
