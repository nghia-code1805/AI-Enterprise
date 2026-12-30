package vn.mep.inventory.internal.placement;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.internal.stock.LotAge;
import vn.mep.inventory.internal.stock.StockPlaces;
import vn.mep.inventory.internal.stock.StockPlaces.Spot;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.StorageLocation;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;

/**
 * Gợi ý ô để cất hàng (KN-2): ô cố định của mặt hàng, ô đang có đúng lô, ô đang có cùng mặt hàng, rồi ô trống; trong mỗi nhóm theo đường đi
 * lấy hàng. Hệ thống không biết sức chứa nên vẫn gợi ý ô đã đầy.
 */
@Service
public class PutAwayService {

    static final int MAX_SUGGESTIONS = 10;

    private final StockPlaces places;
    private final ItemWarehouseSettingRepository settings;
    private final MasterDataApi masterData;

    PutAwayService(StockPlaces places, ItemWarehouseSettingRepository settings, MasterDataApi masterData) {
        this.places = places;
        this.settings = settings;
        this.masterData = masterData;
    }

    /** Vì sao gợi ý ô này. */
    public enum PutAwayReason {
        /** Ô cố định của mặt hàng ở kho. */
        FIXED,

        /** Ô đang có đúng lô này. */
        SAME_LOT,

        /** Ô đang có cùng mặt hàng. */
        SAME_ITEM,

        /** Ô trống, không dành cho mặt hàng khác và chưa có phiếu nào nhắm tới. */
        EMPTY
    }

    public record PutAwaySuggestion(UUID locationId, String locationCode, PutAwayReason reason) {}

    /** Tối đa {@value #MAX_SUGGESTIONS} ô; {@code lotNo} trống thì bỏ nhóm cùng lô. */
    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional
    public List<PutAwaySuggestion> suggest(UUID warehouseId, UUID itemId, @Nullable String lotNo) {
        if (masterData.warehouse(warehouseId).isEmpty()) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy kho " + warehouseId);
        }
        if (masterData.item(itemId).isEmpty()) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy mặt hàng " + itemId);
        }
        Set<UUID> fixed = new HashSet<>();
        Set<UUID> unavailable = new HashSet<>(places.occupied(warehouseId));
        unavailable.addAll(places.targeted(warehouseId));
        for (ItemWarehouseSetting setting : settings.findByWarehouseIdAndFixedLocationIdIsNotNull(warehouseId)) {
            UUID location = setting.getFixedLocationId();
            if (location != null) {
                (setting.getItemId().equals(itemId) ? fixed : unavailable).add(location);
            }
        }
        String wantedLot = lotNo == null || lotNo.isBlank() ? null : lotNo.strip();
        Set<UUID> sameLot = new HashSet<>();
        Set<UUID> sameItem = new HashSet<>();
        for (Spot spot : places.spots(warehouseId, List.of(itemId))) {
            UUID location = spot.locationId();
            if (location == null) {
                continue;
            }
            sameItem.add(location);
            LotAge lot = spot.lot();
            if (lot != null && lot.lotNo().equalsIgnoreCase(wantedLot)) {
                sameLot.add(location);
            }
        }
        List<StorageLocation> bins = masterData.storageLocations(warehouseId).stream()
                .filter(StorageLocation::bin)
                .toList();
        List<PutAwaySuggestion> result = new ArrayList<>();
        Set<UUID> taken = new HashSet<>();
        add(result, taken, bins, PutAwayReason.FIXED, fixed::contains);
        add(result, taken, bins, PutAwayReason.SAME_LOT, sameLot::contains);
        add(result, taken, bins, PutAwayReason.SAME_ITEM, sameItem::contains);
        add(result, taken, bins, PutAwayReason.EMPTY, id -> !unavailable.contains(id));
        return result;
    }

    /**
     * Ô điền sẵn cho các mặt hàng sắp nhập: ô cố định, không có thì ô đang có cùng mặt hàng. Mặt hàng chưa có chỗ quen thì không có trong
     * kết quả: người nhập tự chọn, vì ô trống nào cũng chỉ là đoán. Không kiểm quyền: người gọi đã kiểm.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    Map<UUID, UUID> usualBins(UUID warehouseId, Collection<UUID> itemIds) {
        List<UUID> bins = masterData.storageLocations(warehouseId).stream()
                .filter(StorageLocation::bin)
                .map(StorageLocation::id)
                .toList();
        Map<UUID, UUID> usual = new HashMap<>();
        for (ItemWarehouseSetting setting : settings.findByWarehouseIdAndFixedLocationIdIsNotNull(warehouseId)) {
            UUID location = setting.getFixedLocationId();
            if (location != null && itemIds.contains(setting.getItemId()) && bins.contains(location)) {
                usual.put(setting.getItemId(), location);
            }
        }
        Map<UUID, UUID> current = new HashMap<>();
        for (Spot spot : places.spots(warehouseId, itemIds)) {
            UUID location = spot.locationId();
            if (location != null && bins.contains(location)) {
                current.merge(spot.itemId(), location, (a, b) -> bins.indexOf(a) <= bins.indexOf(b) ? a : b);
            }
        }
        current.forEach(usual::putIfAbsent);
        return usual;
    }

    private static void add(
            List<PutAwaySuggestion> result,
            Set<UUID> taken,
            List<StorageLocation> bins,
            PutAwayReason reason,
            Predicate<UUID> wanted) {
        for (StorageLocation bin : bins) {
            if (result.size() < MAX_SUGGESTIONS && wanted.test(bin.id()) && taken.add(bin.id())) {
                result.add(new PutAwaySuggestion(bin.id(), bin.code(), reason));
            }
        }
    }
}
