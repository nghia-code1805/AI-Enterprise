package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.GoodsReturnReversed;

/** Handler của bộ hạch toán cho PUR-RET-REV (ADR 0068): đảo phiếu xuất trả, ảnh bút toán gốc. */
@Component
class GoodsReturnReversedPostingHandler extends PostingEventHandler {

    GoodsReturnReversedPostingHandler(PostingEngine engine) {
        super(GoodsReturnReversed.EVENT_TYPE, GoodsReturnReversed.EVENT_CODE, engine);
    }
}
