package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.sales.events.OtherIncomeInvoiced;

/**
 * Handler của bộ hạch toán cho SAL-OTH (ADR 0069): hóa đơn thu nhập khác đã phát hành; Nợ 131 theo khách hàng / Có 711 theo dòng, Có
 * 33311, rồi đặt hóa đơn {@code POSTED} qua cổng {@code DocumentPostingTarget} của {@code sales}.
 */
@Component
class OtherIncomeInvoicedPostingHandler extends PostingEventHandler {

    OtherIncomeInvoicedPostingHandler(PostingEngine engine) {
        super(OtherIncomeInvoiced.EVENT_TYPE, OtherIncomeInvoiced.EVENT_CODE, engine);
    }
}
