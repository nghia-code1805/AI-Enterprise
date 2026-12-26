package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.SupplierInvoiceReversed;

/** Handler của bộ hạch toán cho PUR-INV-REV (ADR 0068): đảo hóa đơn mua hàng hóa, ảnh bút toán gốc. */
@Component
class SupplierInvoiceReversedPostingHandler extends PostingEventHandler {

    SupplierInvoiceReversedPostingHandler(PostingEngine engine) {
        super(SupplierInvoiceReversed.EVENT_TYPE_GOODS, SupplierInvoiceReversed.EVENT_CODE_GOODS, engine);
    }
}
