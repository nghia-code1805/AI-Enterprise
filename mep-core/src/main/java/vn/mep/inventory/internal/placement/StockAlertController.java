package vn.mep.inventory.internal.placement;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.inventory.internal.placement.StockAlertService.ExpiringLot;
import vn.mep.inventory.internal.placement.StockAlertService.LowStockItem;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;

/** Cảnh báo của kho; giao diện hỏi lại khi {@code GET /api/updates} báo có thay đổi. Quyền kiểm ở {@link StockAlertService}. */
@RestController
@Profile("api")
public class StockAlertController {

    private final StockAlertService service;

    StockAlertController(StockAlertService service) {
        this.service = service;
    }

    /** Mặt hàng có tồn khả dụng dưới tồn tối thiểu của kho; {@code warehouseId} trống là mọi kho. */
    @GetMapping("/api/low-stock-items")
    public PageResult<LowStockItem> lowStock(
            @RequestParam(required = false) @Nullable UUID warehouseId, PageQuery page) {
        return service.lowStock(warehouseId, page);
    }

    /** Lô còn tồn đã hết hạn hoặc hết hạn trong số ngày báo trước (mặc định 30); {@code warehouseId} trống là mọi kho. */
    @GetMapping("/api/expiring-lots")
    public PageResult<ExpiringLot> expiringLots(
            @RequestParam(required = false) @Nullable UUID warehouseId, PageQuery page) {
        return service.expiringLots(warehouseId, page);
    }
}
