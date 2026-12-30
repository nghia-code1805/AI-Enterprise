package vn.mep.inventory.internal.placement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

/** Ô cố định, tồn tối thiểu của mặt hàng ở từng kho. Quyền kiểm ở {@link ItemWarehouseSettingService}. */
@RestController
@Profile("api")
@RequestMapping("/api/item-warehouse-settings")
public class ItemWarehouseSettingController {

    private final ItemWarehouseSettingService service;

    ItemWarehouseSettingController(ItemWarehouseSettingService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<ItemWarehouseSettingView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable UUID warehouseId,
            @RequestParam(required = false) @Nullable UUID itemId,
            @SortableBy(
                            value = {"updatedAt"},
                            defaultSort = "updatedAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(q, warehouseId, itemId, pageQuery.toPageable()))
                .map(ItemWarehouseSettingController::view);
    }

    /** Mặt hàng chưa có cấu hình ở kho này thì 404. */
    @GetMapping("/{warehouseId}/{itemId}")
    public ResponseEntity<ItemWarehouseSettingView> get(@PathVariable UUID warehouseId, @PathVariable UUID itemId) {
        return response(service.get(warehouseId, itemId));
    }

    /** Khai hoặc thay cả cấu hình; lần khai đầu gửi {@code If-Match: "0"}. */
    @PutMapping("/{warehouseId}/{itemId}")
    public ResponseEntity<ItemWarehouseSettingView> update(
            @PathVariable UUID warehouseId,
            @PathVariable UUID itemId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ItemWarehouseSettingWriteRequest request) {
        return response(service.change(
                warehouseId,
                itemId,
                ETags.parseIfMatch(ifMatch),
                new ItemWarehouseSettingService.Values(
                        request.fixedLocationId(), request.minQuantity(), request.expiryWarningDays())));
    }

    private static ResponseEntity<ItemWarehouseSettingView> response(ItemWarehouseSetting setting) {
        return ResponseEntity.ok().eTag(ETags.of(setting.revision())).body(view(setting));
    }

    private static ItemWarehouseSettingView view(ItemWarehouseSetting setting) {
        return new ItemWarehouseSettingView(
                setting.getWarehouseId(),
                setting.getItemId(),
                setting.getFixedLocationId(),
                setting.getMinQuantity(),
                setting.getExpiryWarningDays());
    }

    /** {@code minQuantity} theo đơn vị cơ sở; trường trống là không khai. */
    public record ItemWarehouseSettingWriteRequest(
            @Nullable UUID fixedLocationId,
            @Nullable @Positive BigDecimal minQuantity,

            @Nullable @Min(0) @Max(ItemWarehouseSettingService.MAX_WARNING_DAYS)
            Integer expiryWarningDays) {}

    public record ItemWarehouseSettingView(
            UUID warehouseId,
            UUID itemId,
            @Nullable UUID fixedLocationId,
            @Nullable BigDecimal minQuantity,
            @Nullable Integer expiryWarningDays) {}
}
