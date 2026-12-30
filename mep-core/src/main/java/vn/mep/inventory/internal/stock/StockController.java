package vn.mep.inventory.internal.stock;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.inventory.internal.CostVisibility;
import vn.mep.masterdata.ItemTracking;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Tồn kho, lô và phương pháp giá xuất kho (ADR 0046): {@code /api/stock-balances} (mặt hàng × kho, kèm số đang giữ và số có
 * thể bán), {@code /api/stock-location-balances} (theo vị trí, lô), {@code /api/lots}, {@code /api/costing-policy}. Giá trị tồn
 * là giá vốn: {@code null} khi thiếu {@code inventory.cost:read}. Quyền kiểm ở service.
 */
@RestController
@Profile("api")
public class StockController {

    private final StockQueryService queries;
    private final CostingPolicyService policies;

    StockController(StockQueryService queries, CostingPolicyService policies) {
        this.queries = queries;
        this.policies = policies;
    }

    /** Tồn theo mặt hàng × kho, xếp theo mã mặt hàng rồi mã kho; mặc định bỏ dòng tồn 0. */
    @GetMapping("/api/stock-balances")
    public PageResult<StockBalanceView> balances(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable UUID itemId,
            @RequestParam(required = false) @Nullable UUID warehouseId,
            @RequestParam(defaultValue = "false") boolean includeEmpty,
            PageQuery pageQuery) {
        boolean cost = CostVisibility.canSeeCost();
        Page<StockBalanceRow> page = queries.balances(q, itemId, warehouseId, includeEmpty, pageQuery);
        Map<UUID, UUID> uoms = queries.baseUoms(
                page.stream().map(StockBalanceRow::getItemId).distinct().toList());
        return PageResult.of(page)
                .map(row -> new StockBalanceView(
                        row.getItemId(),
                        Objects.requireNonNull(uoms.get(row.getItemId()), "baseUomId"),
                        row.getWarehouseId(),
                        row.getQuantity(),
                        row.getReservedQuantity(),
                        row.getQuantity().subtract(row.getReservedQuantity()),
                        cost ? row.getValue() : null,
                        row.getLastMoveAt()));
    }

    /** Tồn theo mặt hàng × kho × vị trí × lô, xếp theo mã mặt hàng rồi mã kho; mặc định bỏ dòng tồn 0. */
    @GetMapping("/api/stock-location-balances")
    public PageResult<StockLocationBalanceView> locationBalances(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable UUID itemId,
            @RequestParam(required = false) @Nullable UUID warehouseId,
            @RequestParam(required = false) @Nullable UUID locationId,
            @RequestParam(required = false) @Nullable UUID lotId,
            @RequestParam(defaultValue = "false") boolean includeEmpty,
            PageQuery pageQuery) {
        Page<StockLocationBalanceRow> page =
                queries.locationBalances(q, itemId, warehouseId, locationId, lotId, includeEmpty, pageQuery);
        Map<UUID, UUID> uoms = queries.baseUoms(
                page.stream().map(StockLocationBalanceRow::getItemId).distinct().toList());
        Map<UUID, Lot> lots = queries.lotsOf(page.stream()
                .map(StockLocationBalanceRow::getLotId)
                .filter(Objects::nonNull)
                .distinct()
                .toList());
        return PageResult.of(page).map(row -> {
            Lot lot = row.getLotId() == null ? null : lots.get(row.getLotId());
            return new StockLocationBalanceView(
                    row.getItemId(),
                    Objects.requireNonNull(uoms.get(row.getItemId()), "baseUomId"),
                    row.getWarehouseId(),
                    row.getLocationId(),
                    row.getLotId(),
                    lot == null ? null : lot.getLotNo(),
                    lot == null ? null : lot.getExpiryDate(),
                    row.isSerial(),
                    row.getQuantity());
        });
    }

    /** Lô và serial của một mặt hàng. */
    @GetMapping("/api/lots")
    public PageResult<LotView> lots(
            @RequestParam UUID itemId,
            @SortableBy(
                            value = {"lotNo", "expiryDate", "createdAt"},
                            defaultSort = "lotNo,asc")
                    PageQuery pageQuery) {
        return PageResult.of(queries.lots(itemId, pageQuery.toPageable()))
                .map(lot -> new LotView(
                        lot.requireId(),
                        lot.getItemId(),
                        lot.getKind(),
                        lot.getLotNo(),
                        lot.getExpiryDate(),
                        lot.getManufacturedOn()));
    }

    /** Phương pháp giá hiện tại; {@code ETag} là phiên bản (0 khi chưa từng đổi). */
    @GetMapping("/api/costing-policy")
    public ResponseEntity<CostingPolicyView> costingPolicy() {
        CostingPolicyService.Current current = policies.current();
        return ResponseEntity.ok().eTag(ETags.of(current.version())).body(new CostingPolicyView(current.method()));
    }

    /** Đổi phương pháp giá (cần đăng nhập hai lớp; bị chặn khi năm hiện tại đã có phiếu kho ghi sổ). */
    @PutMapping("/api/costing-policy")
    public ResponseEntity<CostingPolicyView> changeCostingPolicy(
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody CostingPolicyUpdateRequest request) {
        CostingPolicyService.Current current = policies.change(ETags.parseIfMatch(ifMatch), request.method());
        return ResponseEntity.ok().eTag(ETags.of(current.version())).body(new CostingPolicyView(current.method()));
    }

    /** Số lượng theo {@code baseUomId}. */
    public record StockBalanceView(
            UUID itemId,
            UUID baseUomId,
            UUID warehouseId,
            BigDecimal quantity,
            BigDecimal reservedQuantity,
            BigDecimal availableQuantity,
            @Nullable BigDecimal value,
            @Nullable Instant lastMoveAt) {}

    /** Số lượng theo {@code baseUomId}; {@code locationId} trống là hàng chưa xếp ô. */
    public record StockLocationBalanceView(
            UUID itemId,
            UUID baseUomId,
            UUID warehouseId,
            @Nullable UUID locationId,
            @Nullable UUID lotId,
            @Nullable String lotNo,
            @Nullable LocalDate expiryDate,
            boolean serial,
            BigDecimal quantity) {}

    public record LotView(
            UUID id,
            UUID itemId,
            ItemTracking kind,
            String lotNo,
            @Nullable LocalDate expiryDate,
            @Nullable LocalDate manufacturedOn) {}

    public record CostingPolicyView(CostingMethod method) {}

    public record CostingPolicyUpdateRequest(@NotNull CostingMethod method) {}
}
