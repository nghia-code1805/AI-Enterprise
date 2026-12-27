package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.finance.events.TaxPaid;

/** Handler của bộ hạch toán cho FIN-TAX (ADR 0071): nộp thuế. */
@Component
class TaxPaidPostingHandler extends PostingEventHandler {

    TaxPaidPostingHandler(PostingEngine engine) {
        super(TaxPaid.EVENT_TYPE, TaxPaid.EVENT_CODE, engine);
    }
}
