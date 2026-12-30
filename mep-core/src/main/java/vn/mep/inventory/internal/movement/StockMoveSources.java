package vn.mep.inventory.internal.movement;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.StockMoveSource;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/** Các bean {@link StockMoveSource} theo cặp (loại chứng từ nguồn, loại phiếu); hai bean cùng cặp thì lõi không khởi động (ADR 0051). */
@Component
public class StockMoveSources {

    private final Map<String, Map<MoveType, StockMoveSource>> byType = new HashMap<>();

    StockMoveSources(List<StockMoveSource> sources) {
        for (StockMoveSource source : sources) {
            StockMoveSource previous = byType.computeIfAbsent(
                            source.sourceDocType(), type -> new EnumMap<>(MoveType.class))
                    .put(source.moveType(), source);
            if (previous != null) {
                throw new IllegalStateException("Hai StockMoveSource cho cặp " + source.sourceDocType() + ", "
                        + source.moveType() + ": "
                        + previous.getClass().getName() + " và "
                        + source.getClass().getName() + ".");
            }
        }
    }

    /** Mọi nguồn, thứ tự không quan trọng. */
    public List<StockMoveSource> all() {
        return byType.values().stream()
                .flatMap(candidates -> candidates.values().stream())
                .toList();
    }

    /**
     * Nguồn của loại chứng từ {@code sourceDocType} cho loại phiếu {@code moveType}; {@code moveType} trống được khi nguồn chỉ có một
     * loại phiếu hoặc có loại mặc định ({@link StockMoveSource#isDefault}).
     *
     * @throws BusinessException {@code SOURCE_UNAVAILABLE} khi chưa có nguồn, {@code STOCK_MOVE_INVALID} khi phải nêu loại phiếu
     */
    public StockMoveSource require(String sourceDocType, @Nullable MoveType moveType) {
        Map<MoveType, StockMoveSource> candidates = byType.getOrDefault(sourceDocType, Map.of());
        StockMoveSource preferred = candidates.values().stream()
                .filter(StockMoveSource::isDefault)
                .findFirst()
                .orElse(null);
        if (moveType == null && preferred != null) {
            return preferred;
        }
        if (moveType == null && candidates.size() > 1) {
            throw new BusinessException(
                    InventoryErrorCode.STOCK_MOVE_INVALID,
                    "Phiếu kho có 1 lỗi.",
                    List.of(new FieldViolation(
                            "moveType", "Chứng từ loại " + sourceDocType + " có nhiều loại phiếu kho: chọn một.")));
        }
        StockMoveSource source =
                moveType == null ? candidates.values().stream().findFirst().orElse(null) : candidates.get(moveType);
        if (source == null) {
            throw new BusinessException(
                    InventoryErrorCode.SOURCE_UNAVAILABLE,
                    "Chưa lập được phiếu kho" + (moveType == null ? "" : " loại " + moveType) + " từ chứng từ loại "
                            + sourceDocType + ".");
        }
        return source;
    }
}
