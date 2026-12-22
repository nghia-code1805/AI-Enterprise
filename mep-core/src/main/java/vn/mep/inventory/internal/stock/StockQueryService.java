package vn.mep.inventory.internal.stock;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Đọc tồn kho và lô cho API. Đọc không lọc theo phạm vi đơn vị (như danh mục); giá trị ẩn ở controller khi thiếu quyền. */
@Service
public class StockQueryService {

    private final StockBalanceRepository balances;
    private final StockLocationBalanceRepository locationBalances;
    private final LotRepository lots;

    StockQueryService(
            StockBalanceRepository balances, StockLocationBalanceRepository locationBalances, LotRepository lots) {
        this.balances = balances;
        this.locationBalances = locationBalances;
        this.lots = lots;
    }

    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional(readOnly = true)
    public Page<StockBalanceRow> balances(
            @Nullable UUID itemId, @Nullable UUID warehouseId, boolean includeEmpty, Pageable pageable) {
        return balances.page(itemId, warehouseId, includeEmpty, pageable);
    }

    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional(readOnly = true)
    public Page<StockLocationBalanceRow> locationBalances(
            @Nullable UUID itemId,
            @Nullable UUID warehouseId,
            @Nullable UUID lotId,
            boolean includeEmpty,
            Pageable pageable) {
        return locationBalances.page(itemId, warehouseId, lotId, includeEmpty, pageable);
    }

    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional(readOnly = true)
    public Page<Lot> lots(UUID itemId, Pageable pageable) {
        return lots.findByItemId(itemId, pageable);
    }
}
