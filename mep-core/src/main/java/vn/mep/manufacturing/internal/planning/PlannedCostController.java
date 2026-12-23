package vn.mep.manufacturing.internal.planning;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Giá kế hoạch ({@code /api/planned-costs}). Chỉ thêm và đọc; quyền kiểm ở {@link PlannedCostService}. */
@RestController
@Profile("api")
@RequestMapping("/api/planned-costs")
public class PlannedCostController {

    private final PlannedCostService service;

    PlannedCostController(PlannedCostService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<PlannedCostView> list(
            @RequestParam(required = false) @Nullable UUID itemId,
            @SortableBy(
                            value = {"effectiveFrom", "createdAt"},
                            defaultSort = "effectiveFrom,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(itemId, pageQuery.toPageable())).map(PlannedCostController::view);
    }

    /** Giá hiệu lực của một mặt hàng ở một ngày. */
    @GetMapping("/effective")
    public PlannedCostView effective(
            @RequestParam UUID itemId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return view(service.effective(itemId, date));
    }

    @PostMapping
    public ResponseEntity<PlannedCostView> create(@Valid @RequestBody PlannedCostCreateRequest request) {
        PlannedCost created = service.create(request.itemId(), request.effectiveFrom(), request.unitCost());
        return ResponseEntity.created(URI.create("/api/planned-costs/" + created.requireId()))
                .body(view(created));
    }

    private static PlannedCostView view(PlannedCost cost) {
        return new PlannedCostView(
                cost.requireId(),
                cost.getItemId(),
                cost.getEffectiveFrom(),
                cost.getUnitCost(),
                cost.getCreatedAt(),
                cost.getCreatedBy());
    }

    public record PlannedCostCreateRequest(
            @NotNull UUID itemId,
            @NotNull LocalDate effectiveFrom,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal unitCost) {}

    public record PlannedCostView(
            UUID id,
            UUID itemId,
            LocalDate effectiveFrom,
            BigDecimal unitCost,
            @Nullable Instant createdAt,
            @Nullable UUID createdBy) {}
}
