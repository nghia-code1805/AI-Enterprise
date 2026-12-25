package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.finance.events.SalaryPaid;

/** Handler của bộ hạch toán cho FIN-SAL (ADR 0059): phiếu chi lương, tạm ứng, bảo hiểm, thuế. */
@Component
class SalaryPaidPostingHandler extends PostingEventHandler {

    SalaryPaidPostingHandler(PostingEngine engine) {
        super(SalaryPaid.EVENT_TYPE, SalaryPaid.EVENT_CODE, engine);
    }
}
