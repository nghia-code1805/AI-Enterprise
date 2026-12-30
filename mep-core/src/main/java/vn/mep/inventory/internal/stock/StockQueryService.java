package vn.mep.inventory.internal.stock;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.kernel.PageQuery;

/** Đọc tồn kho và lô cho API. Đọc không lọc theo phạm vi đơn vị (như danh mục); giá trị ẩn ở controller khi thiếu quyền. */
@Service
public class StockQueryService {

    private final StockBalanceRepository balances;
    private final StockLocationBalanceRepository locationBalances;
    private final LotRepository lots;
    private final MasterDataApi masterData;

    StockQueryService(
            StockBalanceRepository balances,
            StockLocationBalanceRepository locationBalances,
            LotRepository lots,
            MasterDataApi masterData) {
        this.balances = balances;
        this.locationBalances = locationBalances;
        this.lots = lots;
        this.masterData = masterData;
    }

    /**
     * Tồn theo mặt hàng × kho, xếp theo mã mặt hàng rồi mã kho.
     *
     * @param q chữ tìm theo mã, tên mặt hàng
     */
    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional(readOnly = true)
    public Page<StockBalanceRow> balances(
            @Nullable String q,
            @Nullable UUID itemId,
            @Nullable UUID warehouseId,
            boolean includeEmpty,
            PageQuery page) {
        return byItemCode(
                balances.countByItem(itemId, warehouseId, includeEmpty),
                q,
                page,
                items -> balances.rows(items, warehouseId, includeEmpty),
                StockBalanceRow::getItemId,
                StockBalanceRow::getWarehouseId);
    }

    /** Tồn theo mặt hàng × kho × vị trí × lô, xếp như {@link #balances}. */
    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional(readOnly = true)
    public Page<StockLocationBalanceRow> locationBalances(
            @Nullable String q,
            @Nullable UUID itemId,
            @Nullable UUID warehouseId,
            @Nullable UUID locationId,
            @Nullable UUID lotId,
            boolean includeEmpty,
            PageQuery page) {
        return byItemCode(
                locationBalances.countByItem(itemId, warehouseId, locationId, lotId, includeEmpty),
                q,
                page,
                items -> locationBalances.rows(items, warehouseId, locationId, lotId, includeEmpty),
                StockLocationBalanceRow::getItemId,
                StockLocationBalanceRow::getWarehouseId);
    }

    /**
     * Cắt trang theo mã mặt hàng mà không nối bảng của {@code masterdata}: đếm số dòng của từng mặt hàng, xếp mặt hàng theo mã, rồi chỉ
     * nạp dòng của những mặt hàng rơi vào trang.
     */
    private <R> Page<R> byItemCode(
            List<StockBalanceRepository.ItemRows> counts,
            @Nullable String q,
            PageQuery page,
            Function<List<UUID>, List<R>> load,
            Function<R, UUID> itemOf,
            Function<R, UUID> warehouseOf) {
        Map<UUID, Long> rows = new HashMap<>();
        counts.forEach(count -> rows.put(count.getItemId(), count.getRows()));
        long first = (long) page.page() * page.size();
        long last = first + page.size();
        Map<UUID, Integer> shown = new HashMap<>();
        long total = 0;
        long skipped = 0;
        for (ItemInfo item : masterData.searchItems(q, rows.keySet())) {
            long size = Objects.requireNonNull(rows.get(item.id()), "rows");
            if (total + size > first && total < last) {
                if (shown.isEmpty()) {
                    skipped = first - total;
                }
                shown.put(item.id(), shown.size());
            }
            total += size;
        }
        List<R> loaded = shown.isEmpty() ? List.of() : load.apply(List.copyOf(shown.keySet()));
        Map<UUID, WarehouseInfo> warehouses = masterData.warehouses(
                loaded.stream().map(warehouseOf).distinct().toList());
        List<R> content = loaded.stream()
                .sorted(Comparator.comparing((R row) -> Objects.requireNonNull(shown.get(itemOf.apply(row)), "item"))
                        .thenComparing(
                                row -> Objects.requireNonNull(warehouses.get(warehouseOf.apply(row)), "warehouse")
                                        .code()))
                .skip(skipped)
                .limit(page.size())
                .toList();
        return new PageImpl<>(content, PageRequest.of(page.page(), page.size()), total);
    }

    /** Đơn vị cơ sở của các mặt hàng trên một trang tồn: số lượng tồn luôn theo đơn vị này. */
    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional(readOnly = true)
    public Map<UUID, UUID> baseUoms(Collection<UUID> itemIds) {
        Map<UUID, UUID> uoms = new HashMap<>();
        masterData.items(itemIds).forEach((id, item) -> uoms.put(id, item.baseUomId()));
        return uoms;
    }

    /** Các lô trên một trang tồn. */
    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional(readOnly = true)
    public Map<UUID, Lot> lotsOf(Collection<UUID> lotIds) {
        Map<UUID, Lot> found = new HashMap<>();
        lots.findAllById(lotIds).forEach(lot -> found.put(lot.requireId(), lot));
        return found;
    }

    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional(readOnly = true)
    public Page<Lot> lots(UUID itemId, Pageable pageable) {
        return lots.findByItemId(itemId, pageable);
    }
}
