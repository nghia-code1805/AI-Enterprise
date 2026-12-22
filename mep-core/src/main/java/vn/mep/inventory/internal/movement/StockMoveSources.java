package vn.mep.inventory.internal.movement;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import vn.mep.inventory.StockMoveSource;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.platform.kernel.BusinessException;

/** Các bean {@link StockMoveSource} theo loại chứng từ nguồn; hai bean cùng loại thì lõi không khởi động. */
@Component
class StockMoveSources {

    private final Map<String, StockMoveSource> byType = new HashMap<>();

    StockMoveSources(List<StockMoveSource> sources) {
        for (StockMoveSource source : sources) {
            StockMoveSource previous = byType.put(source.sourceDocType(), source);
            if (previous != null) {
                throw new IllegalStateException("Hai StockMoveSource cho loại " + source.sourceDocType() + ": "
                        + previous.getClass().getName() + " và "
                        + source.getClass().getName() + ".");
            }
        }
    }

    StockMoveSource require(String sourceDocType) {
        StockMoveSource source = byType.get(sourceDocType);
        if (source == null) {
            throw new BusinessException(
                    InventoryErrorCode.SOURCE_UNAVAILABLE,
                    "Chưa lập được phiếu kho từ chứng từ loại " + sourceDocType + ".");
        }
        return source;
    }
}
