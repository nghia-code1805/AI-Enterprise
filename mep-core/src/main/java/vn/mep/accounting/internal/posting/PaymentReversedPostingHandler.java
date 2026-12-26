package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.finance.events.PaymentReversed;

/** Handler của bộ hạch toán cho FIN-PAY-REV (ADR 0067): phiếu chi đảo; bút toán lấy từ bút toán của phiếu gốc, không cần quy tắc. */
@Component
class PaymentReversedPostingHandler extends PostingEventHandler {

    PaymentReversedPostingHandler(PostingEngine engine) {
        super(PaymentReversed.EVENT_TYPE, PaymentReversed.EVENT_CODE, engine);
    }
}
