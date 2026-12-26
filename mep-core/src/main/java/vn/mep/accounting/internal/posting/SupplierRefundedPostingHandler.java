package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.finance.events.SupplierRefunded;

/** Handler của bộ hạch toán cho FIN-SUP-REF (ADR 0068): nhà cung cấp hoàn tiền. */
@Component
class SupplierRefundedPostingHandler extends PostingEventHandler {

    SupplierRefundedPostingHandler(PostingEngine engine) {
        super(SupplierRefunded.EVENT_TYPE, SupplierRefunded.EVENT_CODE, engine);
    }
}
