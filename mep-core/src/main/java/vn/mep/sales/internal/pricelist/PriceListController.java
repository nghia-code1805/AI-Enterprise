package vn.mep.sales.internal.pricelist;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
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

/** Bảng giá bán ({@code /api/price-lists}); quyền kiểm ở {@link PriceListService}. */
@RestController
@Profile("api")
@RequestMapping(PriceListController.BASE_PATH)
public class PriceListController {

    static final String BASE_PATH = "/api/price-lists";

    private final PriceListService service;

    PriceListController(PriceListService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<PriceListSummaryView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable PriceListStatus status,
            @RequestParam(required = false) @Nullable UUID customerId,
            @SortableBy(
                            value = {"code", "validFrom", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(q, status, customerId, pageQuery.toPageable()))
                .map(PriceListController::summary);
    }

    /** Giá gợi ý của một mặt hàng – đơn vị ở một ngày; không có bảng nào cho giá thì các trường là {@code null}. */
    @GetMapping("/suggested-price")
    public SuggestedPriceView suggestedPrice(
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam UUID itemId,
            @RequestParam UUID uomId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.suggestedPrice(customerId, itemId, uomId, date)
                .map(found -> new SuggestedPriceView(found.priceListId(), found.priceListCode(), found.unitPrice()))
                .orElse(new SuggestedPriceView(null, null, null));
    }

    @PostMapping
    public ResponseEntity<PriceListView> create(@Valid @RequestBody PriceListCreateRequest request) {
        PriceList created = service.create(
                Objects.requireNonNull(request.code(), "code"),
                content(
                        request.name(),
                        request.customerId(),
                        Objects.requireNonNull(request.validFrom(), "validFrom"),
                        request.validTo(),
                        request.lines()));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.requireId()))
                .eTag(ETags.of(created))
                .body(view(created));
    }

    @GetMapping("/{id}")
    public ResponseEntity<PriceListView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<PriceListView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PriceListUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                content(
                        request.name(),
                        request.customerId(),
                        Objects.requireNonNull(request.validFrom(), "validFrom"),
                        request.validTo(),
                        request.lines())));
    }

    @PostMapping("/{id}/deactivate")
    public ResponseEntity<PriceListView> deactivate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.changeStatus(id, ETags.parseIfMatch(ifMatch), PriceListStatus.INACTIVE));
    }

    @PostMapping("/{id}/reactivate")
    public ResponseEntity<PriceListView> reactivate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.changeStatus(id, ETags.parseIfMatch(ifMatch), PriceListStatus.ACTIVE));
    }

    private static PriceListService.Content content(
            String name,
            @Nullable UUID customerId,
            LocalDate validFrom,
            @Nullable LocalDate validTo,
            List<PriceListLineRequest> lines) {
        return new PriceListService.Content(
                name,
                customerId,
                validFrom,
                validTo,
                lines.stream()
                        .map(line -> new PriceListService.LineInput(
                                Objects.requireNonNull(line.itemId(), "itemId"),
                                Objects.requireNonNull(line.uomId(), "uomId"),
                                Objects.requireNonNull(line.unitPrice(), "unitPrice")))
                        .toList());
    }

    private static ResponseEntity<PriceListView> withETag(PriceList priceList) {
        return ResponseEntity.ok().eTag(ETags.of(priceList)).body(view(priceList));
    }

    private static PriceListSummaryView summary(PriceList priceList) {
        return new PriceListSummaryView(
                priceList.requireId(),
                priceList.getCode(),
                priceList.getName(),
                priceList.getCustomerId(),
                priceList.getValidFrom(),
                priceList.getValidTo(),
                priceList.getStatus(),
                Objects.requireNonNull(priceList.getVersion(), "version"));
    }

    private static PriceListView view(PriceList priceList) {
        return new PriceListView(
                priceList.requireId(),
                priceList.getCode(),
                priceList.getName(),
                priceList.getCustomerId(),
                priceList.getValidFrom(),
                priceList.getValidTo(),
                priceList.getStatus(),
                priceList.sortedLines().stream()
                        .map(line -> new PriceListLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getItemId(),
                                line.getUomId(),
                                line.getUnitPrice()))
                        .toList(),
                Objects.requireNonNull(priceList.getVersion(), "version"));
    }

    public record PriceListCreateRequest(
            @NotBlank @Size(max = 30) String code,
            @NotBlank @Size(max = 200) String name,
            @Nullable UUID customerId,
            @NotNull LocalDate validFrom,
            @Nullable LocalDate validTo,
            @NotNull @Size(max = 1000) List<@NotNull @Valid PriceListLineRequest> lines) {}

    public record PriceListUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @Nullable UUID customerId,
            @NotNull LocalDate validFrom,
            @Nullable LocalDate validTo,
            @NotNull @Size(max = 1000) List<@NotNull @Valid PriceListLineRequest> lines) {}

    public record PriceListLineRequest(
            @NotNull UUID itemId,
            @NotNull UUID uomId,
            @NotNull BigDecimal unitPrice) {}

    public record SuggestedPriceView(
            @Nullable UUID priceListId,
            @Nullable String priceListCode,
            @Nullable BigDecimal unitPrice) {}

    public record PriceListSummaryView(
            UUID id,
            String code,
            String name,
            @Nullable UUID customerId,
            LocalDate validFrom,
            @Nullable LocalDate validTo,
            PriceListStatus status,
            long version) {}

    public record PriceListLineView(UUID id, int lineNo, UUID itemId, UUID uomId, BigDecimal unitPrice) {}

    public record PriceListView(
            UUID id,
            String code,
            String name,
            @Nullable UUID customerId,
            LocalDate validFrom,
            @Nullable LocalDate validTo,
            PriceListStatus status,
            List<PriceListLineView> lines,
            long version) {}
}
