package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.hr.events.PayrollApproved;

/**
 * Handler của bộ hạch toán cho HR-PAY-REV: đảo lương phải trả. Nợ 334 / Có tài khoản chi phí (ADR 0058). Bảng lương sang {@code POSTED} qua cổng của {@code hr} khi đủ hai bút toán.
 */
@Component
class PayrollReversedPostingHandler extends PostingEventHandler {

    PayrollReversedPostingHandler(PostingEngine engine) {
        super(PayrollApproved.EVENT_TYPE_REVERSAL, PayrollApproved.EVENT_CODE_REVERSAL, engine);
    }
}
