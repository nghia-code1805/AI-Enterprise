package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.inventory.events.StockCountAdjusted;

/** Handler của bộ hạch toán cho INV-ADJ (thiết kế GĐ 2 mục 4.6): chênh lệch kiểm kê chờ xử lý vào 1381, 3381. */
@Component
class StockCountAdjustedPostingHandler extends PostingEventHandler {

    StockCountAdjustedPostingHandler(PostingEngine engine) {
        super(StockCountAdjusted.EVENT_TYPE, StockCountAdjusted.EVENT_CODE, engine);
    }
}
