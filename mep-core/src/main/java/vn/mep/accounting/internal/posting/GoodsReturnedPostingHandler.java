package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.GoodsReturned;

/** Handler của bộ hạch toán cho PUR-RET (ADR 0068): xuất trả hàng nhà cung cấp. */
@Component
class GoodsReturnedPostingHandler extends PostingEventHandler {

    GoodsReturnedPostingHandler(PostingEngine engine) {
        super(GoodsReturned.EVENT_TYPE, GoodsReturned.EVENT_CODE, engine);
    }
}
