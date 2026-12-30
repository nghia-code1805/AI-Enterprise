package vn.mep.inventory.internal.placement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.inventory.internal.stock.Lot;
import vn.mep.inventory.internal.stock.Lots;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.Amounts;

/**
 * Điền sẵn phiếu kho sắp lập từ một chứng từ nguồn: phần còn lại của từng dòng, và ô quen của mặt hàng khi nhập. Không ghi gì, không có giá.
 * Lô và ô để xuất thì hỏi {@link PickSuggestionService}.
 */
@Service
public class MoveDraftService {

    private final StockMoveService moves;
    private final PutAwayService putAway;
    private final Lots lots;
    private final MasterDataApi masterData;

    MoveDraftService(StockMoveService moves, PutAwayService putAway, Lots lots, MasterDataApi masterData) {
        this.moves = moves;
        this.putAway = putAway;
        this.lots = lots;
        this.masterData = masterData;
    }

    /**
     * Một dòng nguồn còn phần chưa làm.
     *
     * @param quantity     phần còn lại theo đơn vị của dòng nguồn
     * @param baseQuantity phần còn lại theo đơn vị cơ sở
     * @param lotNo        lô bắt buộc của dòng; trống thì người lập tự nêu
     * @param locationId   ô điền sẵn khi nhập; trống khi mặt hàng chưa có ô quen
     */
    public record Line(
            UUID sourceLineId,
            ItemInfo item,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            @Nullable String lotNo,
            @Nullable UUID locationId) {}

    public record MoveDraft(StockMoveService.SourceRemainder remainder, List<Line> lines) {}

    /** Lỗi và phạm vi như {@link StockMoveService#remainder}. Dòng đã làm đủ thì không có trong kết quả. */
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    @Transactional
    public MoveDraft of(String sourceDocType, UUID sourceDocId, @Nullable MoveType moveType) {
        StockMoveService.SourceRemainder remainder = moves.remainder(sourceDocType, sourceDocId, moveType);
        SourceDraft draft = remainder.draft();
        List<SourceDraft.Line> open = draft.lines().stream()
                .filter(line -> line.quantity().signum() > 0)
                .toList();
        List<UUID> itemIds =
                open.stream().map(SourceDraft.Line::itemId).distinct().toList();
        Map<UUID, ItemInfo> items = masterData.items(itemIds);
        Map<UUID, UUID> bins = remainder.source().moveType().direction() == MoveDirection.RECEIPT && !itemIds.isEmpty()
                ? putAway.usualBins(draft.warehouseId(), itemIds)
                : Map.of();
        Map<UUID, Lot> required = lots.byIds(open.stream()
                .map(SourceDraft.Line::lotId)
                .filter(Objects::nonNull)
                .distinct()
                .toList());
        List<Line> lines = new ArrayList<>();
        for (SourceDraft.Line line : open) {
            Lot lot = line.lotId() == null ? null : required.get(line.lotId());
            lines.add(new Line(
                    line.sourceLineId(),
                    Objects.requireNonNull(items.get(line.itemId()), "item"),
                    line.uomId(),
                    line.quantity(),
                    baseOf(line),
                    lot == null ? null : lot.getLotNo(),
                    bins.get(line.itemId())));
        }
        return new MoveDraft(remainder, lines);
    }

    private BigDecimal baseOf(SourceDraft.Line line) {
        BigDecimal base = line.baseQuantity();
        return base != null
                ? base
                : Amounts.quantity(line.quantity()
                        .multiply(masterData
                                .uomFactor(line.itemId(), line.uomId())
                                .orElse(BigDecimal.ONE)));
    }
}
