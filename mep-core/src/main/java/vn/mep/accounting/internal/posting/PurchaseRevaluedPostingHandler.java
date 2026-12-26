package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.PurchaseRevalued;

/** Handler của bộ hạch toán cho PUR-REVAL (ADR 0068): chia lại chênh lệch giá giữa hàng tồn và hàng đã xuất lúc đảo. */
@Component
class PurchaseRevaluedPostingHandler extends PostingEventHandler {

    PurchaseRevaluedPostingHandler(PostingEngine engine) {
        super(PurchaseRevalued.EVENT_TYPE, PurchaseRevalued.EVENT_CODE, engine);
    }
}
