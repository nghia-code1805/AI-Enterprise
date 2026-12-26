package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.sales.events.SalesInvoiceReplaced;

/** Handler của bộ hạch toán cho SAL-INV-REV (ADR 0069): hóa đơn cũ bị thay thế, ảnh bút toán gốc, tiền đã thu đi theo hóa đơn mới. */
@Component
class SalesInvoiceReplacedPostingHandler extends PostingEventHandler {

    SalesInvoiceReplacedPostingHandler(PostingEngine engine) {
        super(SalesInvoiceReplaced.EVENT_TYPE, SalesInvoiceReplaced.EVENT_CODE, engine);
    }
}
