package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.finance.events.SalaryReturned;

/** Handler của bộ hạch toán cho FIN-SAL-RET (ADR 0067): lương ngân hàng trả lại. */
@Component
class SalaryReturnedPostingHandler extends PostingEventHandler {

    SalaryReturnedPostingHandler(PostingEngine engine) {
        super(SalaryReturned.EVENT_TYPE, SalaryReturned.EVENT_CODE, engine);
    }
}
