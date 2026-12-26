package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.finance.events.CustomerRefunded;

/** Handler của bộ hạch toán cho FIN-CUS-REF (ADR 0069): trả tiền cho khách hàng. */
@Component
class CustomerRefundedPostingHandler extends PostingEventHandler {

    CustomerRefundedPostingHandler(PostingEngine engine) {
        super(CustomerRefunded.EVENT_TYPE, CustomerRefunded.EVENT_CODE, engine);
    }
}
