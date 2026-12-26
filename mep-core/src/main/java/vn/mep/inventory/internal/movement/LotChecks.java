package vn.mep.inventory.internal.movement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.stock.LotAge;
import vn.mep.inventory.internal.stock.LotIssue;
import vn.mep.inventory.internal.stock.StockPlaces;
import vn.mep.inventory.internal.stock.StockPlaces.Spot;
import vn.mep.inventory.internal.stock.StockPlaces.SpotKey;

/**
 * Dòng nào của phiếu xuất lấy lô khác lô phải lấy trước (thiết kế GĐ 5 lát 5 mục 4.4). Xét trên tồn <b>sau khi cả phiếu đã trừ</b>, nên thứ
 * tự dòng không gây báo nhầm; phần hàng các phiếu chờ duyệt khác đã nhắm tới coi như không còn, cùng cách với gợi ý lô. Serial không xét.
 */
@Component
class LotChecks {

    private final StockPlaces places;

    LotChecks(StockPlaces places) {
        this.places = places;
    }

    /** Nhận xét về một dòng. */
    record Finding(
            StockMoveLine line,
            LotAge lot,
            LotIssue issue,
            @Nullable LotAge skipped) {}

    /**
     * @param posted tồn đã trừ phiếu này (lúc ghi sổ); {@code false} là xem trước, tự trừ các dòng của phiếu
     */
    @Transactional(propagation = Propagation.MANDATORY)
    List<Finding> of(StockMove move, boolean posted) {
        // Trả nhà cung cấp phải đúng lô đã nhận nên không xét lô nào phải lấy trước.
        if (move.direction() != MoveDirection.ISSUE
                || move.isReversal()
                || move.getMoveType() == MoveType.PURCHASE_RETURN) {
            return List.of();
        }
        Set<UUID> items = new HashSet<>();
        Set<UUID> lotIds = new HashSet<>();
        for (StockMoveLine line : move.sortedLines()) {
            if (line.getLotId() != null) {
                items.add(line.getItemId());
                lotIds.add(line.getLotId());
            }
        }
        if (lotIds.isEmpty()) {
            return List.of();
        }
        Map<UUID, LotAge> own = places.ages(lotIds);
        List<Spot> spots = places.spots(move.getWarehouseId(), items);
        Map<SpotKey, BigDecimal> free =
                StockPlaces.free(spots, places.claims(move.getWarehouseId(), items, move.requireId()));
        if (!posted) {
            for (StockMoveLine line : move.sortedLines()) {
                free.computeIfPresent(
                        new SpotKey(line.getItemId(), line.getLocationId(), line.getLotId()),
                        (key, quantity) -> quantity.subtract(line.getBaseQuantity()));
            }
        }
        Map<UUID, LotAge> earliest = new HashMap<>();
        for (Spot spot : spots) {
            LotAge lot = spot.lot();
            BigDecimal left = free.get(spot.key());
            if (lot == null || lot.expiredOn(move.getDocDate()) || left == null || left.signum() <= 0) {
                continue;
            }
            earliest.merge(spot.itemId(), lot, (a, b) -> LotAge.TAKE_FIRST.compare(b, a) < 0 ? b : a);
        }
        List<Finding> findings = new ArrayList<>();
        for (StockMoveLine line : move.sortedLines()) {
            LotAge lot = line.getLotId() == null ? null : own.get(line.getLotId());
            if (lot == null || lot.serial()) {
                continue;
            }
            LotAge first = earliest.get(line.getItemId());
            if (lot.expiredOn(move.getDocDate())) {
                findings.add(new Finding(line, lot, LotIssue.EXPIRED, null));
            } else if (first != null && LotAge.TAKE_FIRST.compare(first, lot) < 0) {
                findings.add(new Finding(line, lot, LotIssue.SKIPPED_EARLIER, first));
            }
        }
        return findings;
    }
}
