package vn.mep.inventory.internal.placement;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveSource;
import vn.mep.inventory.internal.movement.StockMoveSources;
import vn.mep.inventory.internal.stock.LotAge;
import vn.mep.inventory.internal.stock.StockPlaces;
import vn.mep.inventory.internal.stock.StockPlaces.Spot;
import vn.mep.inventory.internal.stock.StockPlaces.SpotKey;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.StorageLocation;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Gợi ý lấy lô nào, ở ô nào khi xuất (KN-1): lô hết hạn sớm nhất trước, rồi lô nhập trước, trong một lô thì theo đường đi lấy hàng. Không
 * ghi gì, không giữ gì; lô đã hết hạn chỉ đếm chứ không gợi ý (TK-67), phần các phiếu chờ duyệt đã nhắm tới thì trừ ra (TK-69).
 * <p>
 * Transaction không khai chỉ đọc vì tra danh mục và chứng từ nguồn giữ khóa chia sẻ, mà PostgreSQL không cho khóa trong transaction chỉ
 * đọc.
 */
@Service
public class PickSuggestionService {

    private static final Comparator<Spot> LOT_FIRST = Comparator.comparing(
                    Spot::lot, Comparator.nullsFirst(LotAge.TAKE_FIRST.thenComparing(LotAge::lotNo)))
            .thenComparing(spot -> {
                LotAge lot = spot.lot();
                return lot == null ? "" : lot.lotId().toString();
            });

    private final StockPlaces places;
    private final StockMoveSources sources;
    private final MasterDataApi masterData;
    private final Clock clock;

    PickSuggestionService(StockPlaces places, StockMoveSources sources, MasterDataApi masterData, Clock clock) {
        this.places = places;
        this.sources = sources;
        this.masterData = masterData;
        this.clock = clock;
    }

    /** Một nhu cầu và mức đáp ứng, theo đơn vị cơ sở. */
    public record Demand(
            @Nullable UUID sourceLineId,
            UUID itemId,
            UUID uomId,
            BigDecimal required,
            BigDecimal shortage,
            BigDecimal expiredQuantity) {}

    /** Một dòng nên lấy, đủ trường để thành dòng phiếu xuất. */
    public record Pick(
            @Nullable UUID sourceLineId,
            UUID itemId,
            @Nullable UUID lotId,
            @Nullable String lotNo,
            @Nullable LocalDate expiryDate,
            @Nullable UUID locationId,
            @Nullable String locationCode,
            UUID uomId,
            BigDecimal quantity) {}

    public record Suggestion(UUID warehouseId, List<Demand> demands, List<Pick> lines) {}

    /** {@code lotId} khác trống thì chỉ lấy đúng lô đó, kể cả đã quá hạn (trả hàng cho nhà cung cấp). */
    private record Need(
            @Nullable UUID sourceLineId,
            UUID itemId,
            BigDecimal quantity,
            @Nullable UUID lotId) {}

    /** Gợi ý cho {@code quantity} (đơn vị cơ sở) của một mặt hàng. */
    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional
    public Suggestion forItem(UUID warehouseId, UUID itemId, BigDecimal quantity, @Nullable LocalDate date) {
        if (masterData.warehouse(warehouseId).isEmpty()) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy kho " + warehouseId);
        }
        return suggest(warehouseId, List.of(new Need(null, itemId, Amounts.quantity(quantity), null)), date);
    }

    /**
     * Gợi ý cho phần còn lại của mọi dòng của một chứng từ nguồn, ở kho mà nguồn chọn.
     *
     * @throws BusinessException {@code SOURCE_UNAVAILABLE}, {@code VALIDATION} khi loại phiếu không phải phiếu xuất, và lỗi của nguồn khi
     *     chứng từ không dùng được
     */
    @PreAuthorize("hasAuthority('inventory.stock-balance:read')")
    @Transactional
    public Suggestion forSource(
            String sourceDocType, UUID sourceDocId, @Nullable MoveType moveType, @Nullable LocalDate date) {
        StockMoveSource source = sources.require(sourceDocType, moveType);
        if (source.moveType().direction() != MoveDirection.ISSUE) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Chỉ gợi ý được cho phiếu xuất.",
                    List.of(new FieldViolation("moveType", "Chọn một loại phiếu xuất.")));
        }
        SourceDraft draft = source.draft(sourceDocId);
        List<Need> needs = new ArrayList<>();
        for (SourceDraft.Line line : draft.lines()) {
            BigDecimal remaining = line.baseQuantity();
            if (remaining == null) {
                BigDecimal factor =
                        masterData.uomFactor(line.itemId(), line.uomId()).orElse(BigDecimal.ONE);
                remaining = Amounts.quantity(line.quantity().multiply(factor));
            }
            if (remaining.signum() > 0) {
                needs.add(new Need(line.sourceLineId(), line.itemId(), remaining, line.lotId()));
            }
        }
        return suggest(draft.warehouseId(), needs, date);
    }

    private Suggestion suggest(UUID warehouseId, List<Need> needs, @Nullable LocalDate date) {
        LocalDate day = date == null ? LocalDate.now(clock) : date;
        Map<UUID, ItemInfo> items = new HashMap<>();
        for (Need need : needs) {
            if (!items.containsKey(need.itemId())) {
                items.put(
                        need.itemId(),
                        masterData
                                .item(need.itemId())
                                .orElseThrow(() -> new BusinessException(
                                        CommonErrorCode.NOT_FOUND, "Không tìm thấy mặt hàng " + need.itemId())));
            }
        }
        Set<UUID> itemIds = new HashSet<>(items.keySet());
        List<StorageLocation> locations = masterData.storageLocations(warehouseId);
        Map<UUID, Integer> route = new HashMap<>();
        Map<UUID, String> codes = new HashMap<>();
        for (StorageLocation location : locations) {
            route.put(location.id(), route.size());
            codes.put(location.id(), location.code());
        }
        List<Spot> spots = new ArrayList<>(places.spots(warehouseId, itemIds));
        spots.sort(LOT_FIRST.thenComparing(spot -> {
            UUID location = spot.locationId();
            return location == null ? Integer.MAX_VALUE : route.getOrDefault(location, Integer.MAX_VALUE - 1);
        }));
        Map<SpotKey, BigDecimal> free = StockPlaces.free(spots, places.claims(warehouseId, itemIds, null));
        List<Demand> demands = new ArrayList<>();
        List<Pick> picks = new ArrayList<>();
        for (Need need : needs) {
            UUID uomId = item(items, need).baseUomId();
            BigDecimal left = need.quantity();
            BigDecimal expired = BigDecimal.ZERO;
            for (Spot spot : spots) {
                BigDecimal here = free.getOrDefault(spot.key(), BigDecimal.ZERO);
                UUID requiredLot = need.lotId();
                if (!spot.itemId().equals(need.itemId())
                        || here.signum() <= 0
                        || (requiredLot != null
                                && !requiredLot.equals(spot.key().lotId()))) {
                    continue;
                }
                LotAge lot = spot.lot();
                if (requiredLot == null && lot != null && lot.expiredOn(day)) {
                    expired = expired.add(here);
                    continue;
                }
                BigDecimal take = here.min(left);
                if (take.signum() <= 0) {
                    continue;
                }
                UUID location = spot.locationId();
                picks.add(new Pick(
                        need.sourceLineId(),
                        need.itemId(),
                        lot == null ? null : lot.lotId(),
                        lot == null ? null : lot.lotNo(),
                        lot == null ? null : lot.expiryDate(),
                        location,
                        location == null ? null : codes.get(location),
                        uomId,
                        take));
                free.put(spot.key(), here.subtract(take));
                left = left.subtract(take);
            }
            demands.add(new Demand(need.sourceLineId(), need.itemId(), uomId, need.quantity(), left, expired));
        }
        return new Suggestion(warehouseId, demands, picks);
    }

    private static ItemInfo item(Map<UUID, ItemInfo> items, Need need) {
        ItemInfo item = items.get(need.itemId());
        if (item == null) {
            throw new IllegalStateException("Mất mặt hàng " + need.itemId());
        }
        return item;
    }
}
