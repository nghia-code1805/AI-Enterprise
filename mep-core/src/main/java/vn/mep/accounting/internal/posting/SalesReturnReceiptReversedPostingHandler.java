package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.sales.events.SalesReturnReceived;

/** Handler của bộ hạch toán cho SAL-RET-REV: phiếu nhập hàng trả lại bị đảo; Nợ 632 / Có tài khoản của nhóm hàng. */
@Component
class SalesReturnReceiptReversedPostingHandler extends PostingEventHandler {

    SalesReturnReceiptReversedPostingHandler(PostingEngine engine) {
        super(SalesReturnReceived.EVENT_TYPE_REVERSAL, SalesReturnReceived.EVENT_CODE_REVERSAL, engine);
    }
}
