package vn.mep.inventory.internal.label;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.internal.label.LabelCode.ItemLabel;
import vn.mep.inventory.internal.label.LabelCode.LocationLabel;
import vn.mep.inventory.internal.label.LabelCode.LotLabel;
import vn.mep.inventory.internal.stock.Lot;
import vn.mep.inventory.internal.stock.Lots;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.LocationInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.StorageLocation;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Chọn tem cần in cho mặt hàng, lô hoặc vị trí (KN-4). Chỉ đọc; tem in ra không được ghi lại ở đâu. */
@Service
public class StockLabelService {

    static final int MAX_LABELS = 500;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final MasterDataApi masterData;
    private final Lots lots;
    private final JdbcClient jdbc;

    StockLabelService(MasterDataApi masterData, Lots lots, JdbcClient jdbc) {
        this.masterData = masterData;
        this.lots = lots;
        this.jdbc = jdbc;
    }

    /**
     * Chọn đúng một cách; {@code underLocationId} chỉ đi cùng {@code warehouseId}.
     *
     * @param stockMoveId     mọi lô của một phiếu nhập
     * @param warehouseId     mọi vị trí đang dùng của kho
     * @param underLocationId chỉ lấy vị trí này và các vị trí bên dưới
     */
    public record LabelSelection(
            List<UUID> itemIds,
            List<UUID> lotIds,
            @Nullable UUID stockMoveId,
            List<UUID> locationIds,
            @Nullable UUID warehouseId,
            @Nullable UUID underLocationId) {}

    /** @throws BusinessException {@code NOT_FOUND}; {@code VALIDATION} khi cách chọn không hợp hoặc quá {@value #MAX_LABELS} tem */
    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional
    List<StockLabel> labels(LabelSelection selection, int copies) {
        long ways = Stream.of(
                        !selection.itemIds().isEmpty(),
                        !selection.lotIds().isEmpty(),
                        selection.stockMoveId() != null,
                        !selection.locationIds().isEmpty(),
                        selection.warehouseId() != null)
                .filter(Boolean::booleanValue)
                .count();
        if (ways != 1 || (selection.underLocationId() != null && selection.warehouseId() == null)) {
            throw invalid(
                    "itemIds", "Chọn đúng một cách: mặt hàng, lô, phiếu nhập, vị trí, hoặc kho (kèm khu, kệ nếu cần).");
        }
        List<StockLabel> labels;
        if (!selection.itemIds().isEmpty()) {
            labels = items(selection.itemIds());
        } else if (!selection.lotIds().isEmpty()) {
            labels = lots(selection.lotIds());
        } else if (selection.stockMoveId() != null) {
            labels = lotsOfReceipt(selection.stockMoveId());
        } else if (!selection.locationIds().isEmpty()) {
            labels = locations(selection.locationIds());
        } else {
            labels = warehouse(selection.warehouseId(), selection.underLocationId());
        }
        if ((long) labels.size() * copies > MAX_LABELS) {
            throw invalid(
                    "copies",
                    labels.size() + " tem × " + copies + " bản vượt " + MAX_LABELS
                            + " tem một lần; in từng phần (theo khu, kệ hoặc theo từng lô).");
        }
        return labels;
    }

    private List<StockLabel> items(List<UUID> itemIds) {
        Set<UUID> ids = new LinkedHashSet<>(itemIds);
        Map<UUID, ItemInfo> items = masterData.items(ids);
        List<StockLabel> labels = new ArrayList<>();
        for (UUID id : ids) {
            ItemInfo item = items.get(id);
            if (item == null) {
                throw notFound("mặt hàng", id);
            }
            labels.add(new StockLabel(new ItemLabel(item.code()), item.code(), List.of(item.name())));
        }
        return labels;
    }

    private List<StockLabel> lotsOfReceipt(UUID stockMoveId) {
        List<String> directions = jdbc.sql("select direction from inv.stock_move where id = :id")
                .param("id", stockMoveId)
                .query(String.class)
                .list();
        if (directions.isEmpty()) {
            throw notFound("phiếu kho", stockMoveId);
        }
        List<UUID> ids =
                jdbc.sql("""
                        select lot_id from inv.stock_move_line
                        where stock_move_id = :id and lot_id is not null group by lot_id order by min(line_no)
                        """).param("id", stockMoveId).query(UUID.class).list();
        if (!"RECEIPT".equals(directions.get(0)) || ids.isEmpty()) {
            throw invalid("stockMoveId", "Chọn một phiếu nhập có mặt hàng theo lô hoặc serial.");
        }
        return lots(ids);
    }

    private List<StockLabel> lots(List<UUID> lotIds) {
        List<Lot> found = new ArrayList<>();
        for (UUID id : new LinkedHashSet<>(lotIds)) {
            found.add(lots.byId(id).orElseThrow(() -> notFound("lô", id)));
        }
        Map<UUID, ItemInfo> items =
                masterData.items(found.stream().map(Lot::getItemId).toList());
        List<StockLabel> labels = new ArrayList<>();
        for (Lot lot : found) {
            ItemInfo item = items.get(lot.getItemId());
            if (item == null) {
                throw notFound("mặt hàng", lot.getItemId());
            }
            List<String> details = new ArrayList<>();
            if (lot.getExpiryDate() != null) {
                details.add("HSD " + DAY.format(lot.getExpiryDate()));
            }
            details.add(item.code());
            details.add(item.name());
            labels.add(new StockLabel(new LotLabel(item.code(), lot.getLotNo()), lot.getLotNo(), details));
        }
        return labels;
    }

    private List<StockLabel> locations(List<UUID> locationIds) {
        Map<UUID, WarehouseInfo> warehouses = new HashMap<>();
        Map<UUID, StorageLocation> known = new HashMap<>();
        List<StockLabel> labels = new ArrayList<>();
        for (UUID id : new LinkedHashSet<>(locationIds)) {
            LocationInfo location = masterData.location(id).orElseThrow(() -> notFound("vị trí", id));
            WarehouseInfo warehouse = warehouses.computeIfAbsent(location.warehouseId(), warehouseId -> {
                masterData.storageLocations(warehouseId).forEach(each -> known.put(each.id(), each));
                return requireWarehouse(warehouseId);
            });
            StorageLocation place = known.get(id);
            labels.add(label(warehouse, location.code(), place == null ? "" : place.name()));
        }
        return labels;
    }

    private List<StockLabel> warehouse(@Nullable UUID warehouseId, @Nullable UUID underLocationId) {
        if (warehouseId == null) {
            throw new IllegalArgumentException("Thiếu kho");
        }
        WarehouseInfo warehouse = requireWarehouse(warehouseId);
        List<StorageLocation> all = masterData.storageLocations(warehouseId);
        Set<UUID> within = new HashSet<>();
        if (underLocationId != null) {
            if (all.stream().noneMatch(location -> location.id().equals(underLocationId))) {
                throw notFound("vị trí", underLocationId);
            }
            within.add(underLocationId);
            // Cây sâu ba cấp và danh sách không xếp cha trước con, nên quét tới khi không thêm được ai.
            boolean grew = true;
            while (grew) {
                grew = false;
                for (StorageLocation location : all) {
                    grew |= location.parentId() != null
                            && within.contains(location.parentId())
                            && within.add(location.id());
                }
            }
        }
        List<StockLabel> labels = all.stream()
                .filter(StorageLocation::active)
                .filter(location -> underLocationId == null || within.contains(location.id()))
                .map(location -> label(warehouse, location.code(), location.name()))
                .toList();
        if (labels.isEmpty()) {
            throw invalid("warehouseId", "Không có vị trí nào đang dùng để in tem.");
        }
        return labels;
    }

    private static StockLabel label(WarehouseInfo warehouse, String code, String name) {
        return new StockLabel(
                new LocationLabel(warehouse.code(), code), code, List.of("Kho " + warehouse.code(), name));
    }

    private WarehouseInfo requireWarehouse(UUID warehouseId) {
        return masterData.warehouse(warehouseId).orElseThrow(() -> notFound("kho", warehouseId));
    }

    private static BusinessException notFound(String what, UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy " + what + " " + id);
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                CommonErrorCode.VALIDATION, "Không in được tem.", List.of(new FieldViolation(field, message)));
    }
}
