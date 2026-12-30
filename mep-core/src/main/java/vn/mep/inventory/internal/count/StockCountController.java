package vn.mep.inventory.internal.count;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
import vn.mep.inventory.internal.CostVisibility;
import vn.mep.inventory.internal.stock.BaseUnits;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Biên bản kiểm kê kho ({@code /api/stock-counts}); quyền kiểm ở {@link StockCountService}. Giá trị là {@code null} khi người xem thiếu
 * {@code inventory.cost:read}.
 */
@RestController
@Profile("api")
@RequestMapping(StockCountController.BASE_PATH)
public class StockCountController {

    static final String BASE_PATH = "/api/stock-counts";

    private final StockCountService service;
    private final BaseUnits units;

    StockCountController(StockCountService service, BaseUnits units) {
        this.service = service;
        this.units = units;
    }

    @GetMapping
    public PageResult<StockCountSummaryView> list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @RequestParam(required = false) @Nullable UUID warehouseId,
            @SortableBy(
                            value = {"docDate", "docNo", "createdAt"},
                            defaultSort = "docDate,asc")
                    PageQuery pageQuery) {
        boolean cost = CostVisibility.canSeeCost();
        return PageResult.of(service.page(from, to, q, status, warehouseId, pageQuery.toPageable()))
                .map(count -> summary(count, cost));
    }

    /** Lập biên bản: hệ thống chép các chỗ còn tồn của kho, hoặc của các mặt hàng chọn. */
    @PostMapping
    public ResponseEntity<StockCountView> create(@Valid @RequestBody StockCountCreateRequest request) {
        List<UUID> items = request.itemIds();
        StockCount count = service.create(
                Objects.requireNonNull(request.warehouseId(), "warehouseId"),
                Objects.requireNonNull(request.docDate(), "docDate"),
                blankToNull(request.note()),
                items == null ? List.of() : items);
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + count.requireId()))
                .eTag(ETags.of(count))
                .body(view(count));
    }

    @GetMapping("/{id}")
    public ResponseEntity<StockCountView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Nhập số đếm: thay cả bộ dòng; số hệ thống chép lại theo tồn hiện tại. */
    @PutMapping("/{id}")
    public ResponseEntity<StockCountView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody StockCountUpdateRequest request) {
        return withETag(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                Objects.requireNonNull(request.docDate(), "docDate"),
                blankToNull(request.note()),
                request.lines().stream()
                        .map(line -> new StockCountService.LineInput(
                                Objects.requireNonNull(line.itemId(), "itemId"),
                                line.locationId(),
                                line.lotNo(),
                                line.countedQuantity(),
                                line.unitCost(),
                                blankToNull(line.note())))
                        .toList()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    /** Chép lại số hệ thống theo tồn hiện tại, giữ số đếm. */
    @PostMapping("/{id}/recalculate")
    public ResponseEntity<StockCountView> recalculate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.recalculate(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<StockCountView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable StockCountCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    /** Duyệt một cấp; duyệt đủ cấp thì điều chỉnh tồn và chuyển {@code POSTED}. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<StockCountView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable StockCountApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<StockCountView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable StockCountCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private ResponseEntity<StockCountView> withETag(StockCount count) {
        return ResponseEntity.ok().eTag(ETags.of(count)).body(view(count));
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static StockCountSummaryView summary(StockCount count, boolean cost) {
        return new StockCountSummaryView(
                count.requireId(),
                count.getDocNo(),
                count.getDocDate(),
                count.getStatus(),
                count.getOrgUnitId(),
                count.getWarehouseId(),
                count.getNote(),
                cost ? count.getShortageTotal() : null,
                cost ? count.getSurplusTotal() : null,
                Objects.requireNonNull(count.getVersion(), "version"));
    }

    private StockCountView view(StockCount count) {
        boolean cost = CostVisibility.canSeeCost();
        // Đơn giá do người kiểm kê nhập cho hàng thừa, không phải giá vốn của kho: ẩn đi thì lần lưu sau gửi lên ô
        // trống và mất nó.
        boolean counter = cost
                || CurrentUser.current()
                        .map(user -> user.hasPermission("inventory.stock-count:create"))
                        .orElse(true);
        Map<UUID, String> lotNumbers = service.lotNumbers(count);
        Map<UUID, UUID> uoms = units.of(
                count.sortedLines().stream().map(StockCountLine::getItemId).toList());
        return new StockCountView(
                count.requireId(),
                count.getDocNo(),
                count.getDocDate(),
                count.getStatus(),
                count.getOrgUnitId(),
                count.getWarehouseId(),
                count.getNote(),
                cost ? count.getShortageTotal() : null,
                cost ? count.getSurplusTotal() : null,
                count.sortedLines().stream()
                        .map(line -> new StockCountLineView(
                                line.requireId(),
                                line.getLineNo(),
                                line.getItemId(),
                                Objects.requireNonNull(uoms.get(line.getItemId()), "baseUomId"),
                                line.getLocationId(),
                                line.getLotId(),
                                line.getLotId() == null ? null : lotNumbers.get(line.getLotId()),
                                line.getSystemQuantity(),
                                line.getCountedQuantity(),
                                counter ? line.getUnitCost() : null,
                                cost ? line.getAmount() : null,
                                line.getNote()))
                        .toList(),
                Objects.requireNonNull(count.getVersion(), "version"));
    }

    /** {@code itemIds} trống là cả kho. */
    public record StockCountCreateRequest(
            @NotNull UUID warehouseId,
            @NotNull LocalDate docDate,
            @Nullable @Size(max = 500) String note,
            @Nullable @Size(max = 1000) List<@NotNull UUID> itemIds) {}

    public record StockCountUpdateRequest(
            @NotNull LocalDate docDate,
            @Nullable @Size(max = 500) String note,
            @NotNull @Size(min = 1, max = 5000) List<@Valid @NotNull StockCountLineRequest> lines) {}

    /** Số đếm theo đơn vị cơ sở; {@code unitCost} chỉ cần khi thừa hàng mà mặt hàng không còn tồn ở kho. */
    public record StockCountLineRequest(
            @NotNull UUID itemId,
            @Nullable UUID locationId,
            @Nullable @Size(max = 100) String lotNo,
            @Nullable BigDecimal countedQuantity,
            @Nullable BigDecimal unitCost,
            @Nullable @Size(max = 500) String note) {}

    public record StockCountCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record StockCountApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record StockCountSummaryView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            DocumentStatus status,
            UUID orgUnitId,
            UUID warehouseId,
            @Nullable String note,
            @Nullable BigDecimal shortageTotal,
            @Nullable BigDecimal surplusTotal,
            long version) {}

    /** Số lượng theo {@code baseUomId}. */
    public record StockCountLineView(
            UUID id,
            int lineNo,
            UUID itemId,
            UUID baseUomId,
            @Nullable UUID locationId,
            @Nullable UUID lotId,
            @Nullable String lotNo,
            BigDecimal systemQuantity,
            @Nullable BigDecimal countedQuantity,
            @Nullable BigDecimal unitCost,
            @Nullable BigDecimal amount,
            @Nullable String note) {}

    public record StockCountView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            DocumentStatus status,
            UUID orgUnitId,
            UUID warehouseId,
            @Nullable String note,
            @Nullable BigDecimal shortageTotal,
            @Nullable BigDecimal surplusTotal,
            List<StockCountLineView> lines,
            long version) {}
}
