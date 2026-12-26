package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.finance.events.ReceiptReversed;

/** Handler của bộ hạch toán cho FIN-RCV-REV (ADR 0067): phiếu thu đảo; bút toán lấy từ bút toán của phiếu gốc, không cần quy tắc. */
@Component
class ReceiptReversedPostingHandler extends PostingEventHandler {

    ReceiptReversedPostingHandler(PostingEngine engine) {
        super(ReceiptReversed.EVENT_TYPE, ReceiptReversed.EVENT_CODE, engine);
    }
}
