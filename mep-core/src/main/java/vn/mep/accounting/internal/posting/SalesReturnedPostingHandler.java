package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.sales.events.SalesReturned;

/** Handler của bộ hạch toán cho SAL-RET (ADR 0048, 0049): hóa đơn điều chỉnh đã phát hành; Nợ 521, Nợ 33311 / Có 131 đóng hóa đơn gốc, rồi đặt chứng từ trả lại
 * {@code POSTED}. */
@Component
class SalesReturnedPostingHandler extends PostingEventHandler {

    SalesReturnedPostingHandler(PostingEngine engine) {
        super(SalesReturned.EVENT_TYPE, SalesReturned.EVENT_CODE, engine);
    }
}
