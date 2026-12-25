package vn.mep.inventory.internal.label;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.internal.stock.Lot;
import vn.mep.inventory.internal.stock.Lots;
import vn.mep.masterdata.BarcodeInfo;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.LocationInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;

/**
 * Tra một mã vừa quét: tem của MEP thì có nhiều nhất một kết quả; mã khác thì tìm trong mã vạch, mã hàng và số lô rồi trả mọi chỗ khớp cho
 * người quét chọn (TK-76). Không khớp là danh sách trống, không phải lỗi.
 */
@Service
public class ScanService {

    /** Nhiều mặt hàng trùng một số lô là chuyện thường; lô còn hàng đứng trước nên phần bị cắt là lô đã hết. */
    static final int MAX_LOTS = 50;

    private final MasterDataApi masterData;
    private final Lots lots;
    private final JdbcClient jdbc;

    ScanService(MasterDataApi masterData, Lots lots, JdbcClient jdbc) {
        this.masterData = masterData;
        this.lots = lots;
        this.jdbc = jdbc;
    }

    /** Mã quét được là gì. */
    public enum ScannedKind {
        ITEM,
        LOT,
        LOCATION
    }

    /**
     * Một chỗ khớp; trường không thuộc loại đó thì trống.
     *
     * @param active mặt hàng, hoặc vị trí, còn đang dùng
     * @param uomId  đơn vị tính của mã vạch, hoặc đơn vị cơ sở của mặt hàng
     */
    public record ScanMatch(
            ScannedKind kind,
            boolean active,
            @Nullable UUID itemId,
            @Nullable String itemCode,
            @Nullable String itemName,
            @Nullable UUID uomId,
            @Nullable String uomName,
            @Nullable UUID lotId,
            @Nullable String lotNo,
            @Nullable LocalDate expiryDate,
            @Nullable UUID warehouseId,
            @Nullable String warehouseCode,
            @Nullable UUID locationId,
            @Nullable String locationCode) {}

    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional
    public List<ScanMatch> find(String scanned) {
        String code = scanned.strip();
        Optional<LabelCode> label = LabelCode.parse(code);
        if (label.isPresent()) {
            return switch (label.get()) {
                case LabelCode.ItemLabel item ->
                    itemByCode(item.itemCode()).map(ScanService.this::item).stream()
                            .toList();
                case LabelCode.LotLabel lot ->
                    itemByCode(lot.itemCode())
                            .flatMap(item -> lots.find(item.id(), lot.lotNo()).map(found -> lot(item, found)))
                            .stream()
                            .toList();
                case LabelCode.LocationLabel location ->
                    location(location.warehouseCode(), location.locationCode()).stream()
                            .toList();
            };
        }
        List<ScanMatch> matches = new ArrayList<>();
        Set<UUID> found = new HashSet<>();
        Optional<BarcodeInfo> barcode = masterData.barcode(code);
        barcode.flatMap(info -> masterData.item(info.itemId())).ifPresent(item -> {
            found.add(item.id());
            matches.add(item(item, barcode.get().uomId()));
        });
        itemByCode(code).filter(item -> found.add(item.id())).ifPresent(item -> matches.add(item(item)));
        matches.addAll(lotsNumbered(code));
        return matches;
    }

    private Optional<ItemInfo> itemByCode(String code) {
        return masterData.itemIdByCode(code).flatMap(masterData::item);
    }

    private Optional<ScanMatch> location(String warehouseCode, String locationCode) {
        WarehouseInfo warehouse = masterData
                .warehouseIdByCode(warehouseCode)
                .flatMap(masterData::warehouse)
                .orElse(null);
        if (warehouse == null) {
            return Optional.empty();
        }
        return masterData
                .locationIdByCode(warehouse.id(), locationCode)
                .flatMap(masterData::location)
                .map(location -> location(warehouse, location));
    }

    private static ScanMatch location(WarehouseInfo warehouse, LocationInfo location) {
        return new ScanMatch(
                ScannedKind.LOCATION,
                location.active() && warehouse.active(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                warehouse.id(),
                warehouse.code(),
                location.id(),
                location.code());
    }

    private List<ScanMatch> lotsNumbered(String lotNo) {
        List<UUID> ids = jdbc.sql("""
                        select lot.id from inv.lot lot where lower(lot.lot_no) = lower(:lotNo)
                        order by exists (
                            select 1 from inv.stock_location_balance b where b.lot_id = lot.id and b.quantity > 0) desc,
                            lot.id desc
                        limit :size
                        """)
                .param("lotNo", lotNo)
                .param("size", MAX_LOTS)
                .query(UUID.class)
                .list();
        List<Lot> found = ids.stream().flatMap(id -> lots.byId(id).stream()).toList();
        Map<UUID, ItemInfo> items =
                masterData.items(found.stream().map(Lot::getItemId).toList());
        List<ScanMatch> matches = new ArrayList<>();
        for (Lot lot : found) {
            ItemInfo item = items.get(lot.getItemId());
            if (item != null) {
                matches.add(lot(item, lot));
            }
        }
        return matches;
    }

    private ScanMatch item(ItemInfo item) {
        return item(item, item.baseUomId());
    }

    private ScanMatch item(ItemInfo item, UUID uomId) {
        return of(ScannedKind.ITEM, item, uomId, null);
    }

    private ScanMatch lot(ItemInfo item, Lot lot) {
        return of(ScannedKind.LOT, item, item.baseUomId(), lot);
    }

    private ScanMatch of(ScannedKind kind, ItemInfo item, UUID uomId, @Nullable Lot lot) {
        return new ScanMatch(
                kind,
                item.active(),
                item.id(),
                item.code(),
                item.name(),
                uomId,
                masterData.uomName(uomId).orElse(null),
                lot == null ? null : lot.requireId(),
                lot == null ? null : lot.getLotNo(),
                lot == null ? null : lot.getExpiryDate(),
                null,
                null,
                null,
                null);
    }
}
