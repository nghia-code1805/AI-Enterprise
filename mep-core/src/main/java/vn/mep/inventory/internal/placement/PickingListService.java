package vn.mep.inventory.internal.placement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.StockPartnerType;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveLine;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.inventory.internal.placement.PickingList.PickingLine;
import vn.mep.inventory.internal.placement.PickingList.PickingMove;
import vn.mep.inventory.internal.placement.PickingList.PickingPart;
import vn.mep.inventory.internal.stock.LotAge;
import vn.mep.inventory.internal.stock.StockPlaces;
import vn.mep.inventory.internal.stock.StockPlaces.SpotKey;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.PartnerInfo;
import vn.mep.masterdata.StorageLocation;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Lập danh sách đi lấy hàng từ các phiếu xuất và phiếu chuyển đang chờ duyệt (TK-74): lúc này số đã chốt mà tồn chưa trừ, thủ kho lấy đủ
 * rồi mới duyệt.
 */
@Service
public class PickingListService {

    static final int MAX_MOVES = 50;

    private final StockMoveService moves;
    private final StockPlaces places;
    private final MasterDataApi masterData;

    PickingListService(StockMoveService moves, StockPlaces places, MasterDataApi masterData) {
        this.moves = moves;
        this.places = places;
        this.masterData = masterData;
    }

    /**
     * @throws BusinessException {@code NOT_FOUND}; {@code DOCUMENT_INVALID_STATE} khi có phiếu không chờ duyệt; {@code VALIDATION} khi
     *     số phiếu, loại phiếu hay kho không hợp
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional
    public PickingList of(List<UUID> moveIds) {
        List<UUID> ids = List.copyOf(new LinkedHashSet<>(moveIds));
        if (ids.isEmpty() || ids.size() > MAX_MOVES) {
            throw invalid("Chọn từ 1 đến " + MAX_MOVES + " phiếu.");
        }
        List<StockMove> selected = ids.stream().map(moves::get).toList();
        UUID warehouseId = selected.get(0).getWarehouseId();
        for (StockMove move : selected) {
            if (move.direction() == MoveDirection.RECEIPT || move.isReversal()) {
                throw invalid("Chỉ lấy hàng cho phiếu xuất và phiếu chuyển kho, không cho phiếu nhập hay phiếu đảo.");
            }
            if (!move.getWarehouseId().equals(warehouseId)) {
                throw invalid("Các phiếu phải lấy hàng ở cùng một kho.");
            }
            if (move.getStatus() != DocumentStatus.PENDING_APPROVAL) {
                throw new BusinessException(
                        DocumentErrorCode.DOCUMENT_INVALID_STATE,
                        "Phiếu " + move.requireId() + " không ở trạng thái chờ duyệt.");
            }
        }
        WarehouseInfo warehouse = masterData
                .warehouse(warehouseId)
                .orElseThrow(() -> new IllegalStateException("Mất kho " + warehouseId));
        List<PickingMove> headers = new ArrayList<>();
        // Mỗi chỗ: phần của từng phiếu theo thứ tự phiếu; hai dòng của một phiếu cùng một chỗ thì cộng lại.
        Map<SpotKey, TreeMap<Integer, BigDecimal>> parts = new HashMap<>();
        for (StockMove move : selected) {
            int sequence = headers.size() + 1;
            headers.add(header(sequence, move));
            for (StockMoveLine line : move.sortedLines()) {
                parts.computeIfAbsent(
                                new SpotKey(line.getItemId(), line.getLocationId(), line.getLotId()),
                                key -> new TreeMap<>())
                        .merge(sequence, line.getBaseQuantity(), BigDecimal::add);
            }
        }
        return new PickingList(warehouseId, warehouse.code(), headers, lines(warehouseId, ids, parts));
    }

    private PickingMove header(int sequence, StockMove move) {
        UUID partnerId = move.getPartnerId();
        String partner = partnerId == null
                ? null
                : (move.getPartnerType() == StockPartnerType.CUSTOMER
                                ? masterData.customer(partnerId)
                                : masterData.supplier(partnerId))
                        .map(PartnerInfo::name)
                        .orElse(null);
        UUID toWarehouse = move.getToWarehouseId();
        return new PickingMove(
                sequence,
                move.requireId(),
                move.direction(),
                move.getDocDate(),
                partner,
                toWarehouse == null
                        ? null
                        : masterData
                                .warehouse(toWarehouse)
                                .map(WarehouseInfo::code)
                                .orElse(null),
                move.getNote());
    }

    private List<PickingLine> lines(
            UUID warehouseId, List<UUID> moveIds, Map<SpotKey, TreeMap<Integer, BigDecimal>> parts) {
        Map<UUID, Integer> route = new HashMap<>();
        Map<UUID, String> codes = new HashMap<>();
        for (StorageLocation location : masterData.storageLocations(warehouseId)) {
            route.put(location.id(), route.size());
            codes.put(location.id(), location.code());
        }
        Set<UUID> itemIds = new HashSet<>();
        Set<UUID> lotIds = new HashSet<>();
        for (SpotKey spot : parts.keySet()) {
            itemIds.add(spot.itemId());
            if (spot.lotId() != null) {
                lotIds.add(spot.lotId());
            }
        }
        Map<UUID, ItemInfo> items = masterData.items(itemIds);
        Map<UUID, LotAge> lots = places.ages(lotIds);
        Map<UUID, String> uoms = new HashMap<>();
        List<PickingLine> lines = new ArrayList<>();
        parts.forEach((spot, byMove) -> {
            ItemInfo item = Objects.requireNonNull(items.get(spot.itemId()), "item");
            UUID locationId = spot.locationId();
            LotAge lot = spot.lotId() == null ? null : lots.get(spot.lotId());
            List<PickingPart> shares = byMove.entrySet().stream()
                    .map(part -> new PickingPart(part.getKey(), moveIds.get(part.getKey() - 1), part.getValue()))
                    .toList();
            lines.add(new PickingLine(
                    locationId,
                    locationId == null ? null : codes.get(locationId),
                    item.id(),
                    item.code(),
                    item.name(),
                    spot.lotId(),
                    lot == null ? null : lot.lotNo(),
                    lot == null ? null : lot.expiryDate(),
                    item.baseUomId(),
                    uoms.computeIfAbsent(
                            item.baseUomId(), id -> masterData.uomName(id).orElse("")),
                    byMove.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add),
                    shares));
        });
        lines.sort(Comparator.<PickingLine>comparingInt(line -> position(route, line.locationId()))
                .thenComparing(PickingLine::itemCode)
                .thenComparing(PickingLine::lotNo, Comparator.nullsFirst(Comparator.naturalOrder())));
        return lines;
    }

    private static int position(Map<UUID, Integer> route, @Nullable UUID locationId) {
        return locationId == null ? Integer.MAX_VALUE : route.getOrDefault(locationId, Integer.MAX_VALUE - 1);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(
                CommonErrorCode.VALIDATION,
                "Không lập được danh sách lấy hàng.",
                List.of(new FieldViolation("moveIds", message)));
    }
}
