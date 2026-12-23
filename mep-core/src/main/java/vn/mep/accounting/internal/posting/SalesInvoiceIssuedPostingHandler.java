package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.sales.events.SalesInvoiceIssued;

/**
 * Handler của bộ hạch toán cho SAL-INV (ADR 0048, 0049): hóa đơn bán đã phát hành; Nợ 131 theo khách hàng / Có 511, Có 33311, rồi đặt
 * hóa đơn {@code POSTED} qua cổng {@code DocumentPostingTarget} của {@code sales}.
 */
@Component
class SalesInvoiceIssuedPostingHandler extends PostingEventHandler {

    SalesInvoiceIssuedPostingHandler(PostingEngine engine) {
        super(SalesInvoiceIssued.EVENT_TYPE, SalesInvoiceIssued.EVENT_CODE, engine);
    }
}
