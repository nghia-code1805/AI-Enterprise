package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.SupplierInvoiceReversed;

/** Handler của bộ hạch toán cho PUR-SVC-REV (ADR 0068): đảo hóa đơn mua dịch vụ, ảnh bút toán gốc. */
@Component
class ServiceInvoiceReversedPostingHandler extends PostingEventHandler {

    ServiceInvoiceReversedPostingHandler(PostingEngine engine) {
        super(SupplierInvoiceReversed.EVENT_TYPE_SERVICE, SupplierInvoiceReversed.EVENT_CODE_SERVICE, engine);
    }
}
