package vn.mep.inventory.internal.placement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.LocationInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.StorageLocation;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Ô cố định, tồn tối thiểu và số ngày báo trước hạn dùng của một mặt hàng ở một kho (TK-77, TK-79). Thủ kho tự khai trong phạm vi đơn vị
 * của kho; không số nào ở đây đổi tồn, giá trị hay sổ sách.
 */
@Service
public class ItemWarehouseSettingService {

    static final String TOPIC = "inv.item_warehouse_setting";

    static final int MAX_WARNING_DAYS = 3650;

    private static final String UPDATE = "inventory.item-setting:update";

    private final ItemWarehouseSettingRepository settings;
    private final MasterDataApi masterData;
    private final PlatformApi platform;

    ItemWarehouseSettingService(
            ItemWarehouseSettingRepository settings, MasterDataApi masterData, PlatformApi platform) {
        this.settings = settings;
        this.masterData = masterData;
        this.platform = platform;
    }

    /** Ba giá trị của cấu hình; trống là không khai. */
    public record Values(
            @Nullable UUID fixedLocationId,
            @Nullable BigDecimal minQuantity,
            @Nullable Integer expiryWarningDays) {}

    /** Một dòng của tệp nhập: giá trị trống thì giữ điều đã khai. */
    record Merge(UUID warehouseId, UUID itemId, Values values) {}

    /** @param q chữ tìm trong mã, tên mặt hàng (ADR 0072); trống là mọi mặt hàng */
    @PreAuthorize("hasAuthority('inventory.item-setting:read')")
    @Transactional(readOnly = true)
    public Page<ItemWarehouseSetting> page(
            @Nullable String q, @Nullable UUID warehouseId, @Nullable UUID itemId, Pageable pageable) {
        if (q == null || q.isBlank()) {
            return settings.page(warehouseId, itemId, true, List.of(), pageable);
        }
        List<UUID> matching = masterData.searchItems(q, settings.configuredItems(warehouseId)).stream()
                .map(ItemInfo::id)
                .toList();
        return settings.page(warehouseId, itemId, false, matching, pageable);
    }

    @PreAuthorize("hasAuthority('inventory.item-setting:read')")
    @Transactional(readOnly = true)
    public ItemWarehouseSetting get(UUID warehouseId, UUID itemId) {
        return settings.findByItemIdAndWarehouseId(itemId, warehouseId)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Mặt hàng " + itemId + " chưa có cấu hình ở kho " + warehouseId));
    }

    /**
     * Khai hoặc thay cả cấu hình; chưa khai thì {@code expectedRevision} là 0. Hai người cùng khai lần đầu thì chỉ mục duy nhất chặn người
     * sau ({@code CONFLICT}).
     *
     * @throws BusinessException {@code ITEM_SETTING_INVALID}, {@code CONFLICT}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('inventory.item-setting:update')")
    @Transactional
    public ItemWarehouseSetting change(UUID warehouseId, UUID itemId, long expectedRevision, Values values) {
        check(warehouseId, itemId, values, new HashMap<>());
        ItemWarehouseSetting setting =
                settings.findByItemIdAndWarehouseId(itemId, warehouseId).orElse(null);
        if ((setting == null ? 0 : setting.revision()) != expectedRevision) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "Cấu hình đã đổi; tải lại rồi thử lại.");
        }
        return save(setting == null ? new ItemWarehouseSetting(itemId, warehouseId) : setting, values);
    }

    /** Ghi các dòng của tệp nhập; giá trị trống giữ nguyên điều đã khai. */
    @PreAuthorize("hasAuthority('inventory.item-setting:update')")
    @Transactional
    void merge(List<Merge> rows) {
        Map<UUID, Set<UUID>> bins = new HashMap<>();
        for (Merge row : rows) {
            check(row.warehouseId(), row.itemId(), row.values(), bins);
            ItemWarehouseSetting setting = settings.findByItemIdAndWarehouseId(row.itemId(), row.warehouseId())
                    .orElseGet(() -> new ItemWarehouseSetting(row.itemId(), row.warehouseId()));
            UUID location = row.values().fixedLocationId();
            BigDecimal minimum = row.values().minQuantity();
            Integer days = row.values().expiryWarningDays();
            save(
                    setting,
                    new Values(
                            location == null ? setting.getFixedLocationId() : location,
                            minimum == null ? setting.getMinQuantity() : minimum,
                            days == null ? setting.getExpiryWarningDays() : days));
        }
    }

    private ItemWarehouseSetting save(ItemWarehouseSetting setting, Values values) {
        BigDecimal minimum = values.minQuantity();
        setting.change(
                values.fixedLocationId(),
                minimum == null ? null : Amounts.quantity(minimum),
                values.expiryWarningDays());
        ItemWarehouseSetting saved = settings.saveAndFlush(setting);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private void check(UUID warehouseId, UUID itemId, Values values, Map<UUID, Set<UUID>> bins) {
        WarehouseInfo warehouse = masterData
                .warehouse(warehouseId)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy kho " + warehouseId));
        ItemInfo item = masterData
                .item(itemId)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy mặt hàng " + itemId));
        masterData.requireWriteScope(UPDATE, warehouse.orgUnitId(), "kho " + warehouse.code());
        List<FieldViolation> violations = new ArrayList<>();
        if (!item.stocked()) {
            violations.add(new FieldViolation("itemId", "Mặt hàng " + item.code() + " không lưu kho."));
        }
        UUID locationId = values.fixedLocationId();
        if (locationId != null) {
            LocationInfo location = masterData.location(locationId).orElse(null);
            if (location == null || !location.warehouseId().equals(warehouseId)) {
                violations.add(
                        new FieldViolation("fixedLocationId", "Vị trí không thuộc kho " + warehouse.code() + "."));
            } else if (!bins.computeIfAbsent(warehouseId, this::bins).contains(locationId)) {
                violations.add(new FieldViolation(
                        "fixedLocationId",
                        "Vị trí " + location.code() + " đã ngừng dùng hoặc còn vị trí con: chọn một ô."));
            }
        }
        if (values.expiryWarningDays() != null && !item.hasExpiry()) {
            violations.add(
                    new FieldViolation("expiryWarningDays", "Mặt hàng " + item.code() + " không theo dõi hạn dùng."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    InventoryErrorCode.ITEM_SETTING_INVALID, "Cấu hình có " + violations.size() + " lỗi.", violations);
        }
    }

    private Set<UUID> bins(UUID warehouseId) {
        Set<UUID> bins = new HashSet<>();
        for (StorageLocation location : masterData.storageLocations(warehouseId)) {
            if (location.bin()) {
                bins.add(location.id());
            }
        }
        return bins;
    }
}
