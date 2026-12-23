package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.sales.events.SalesReturnReceived;

/** Handler của bộ hạch toán cho SAL-RET-GR (thiết kế GĐ 2 mục 6.6): hàng trả lại đã nhập kho; Nợ tài khoản của nhóm hàng / Có 632. */
@Component
class SalesReturnReceivedPostingHandler extends PostingEventHandler {

    SalesReturnReceivedPostingHandler(PostingEngine engine) {
        super(SalesReturnReceived.EVENT_TYPE, SalesReturnReceived.EVENT_CODE, engine);
    }
}
