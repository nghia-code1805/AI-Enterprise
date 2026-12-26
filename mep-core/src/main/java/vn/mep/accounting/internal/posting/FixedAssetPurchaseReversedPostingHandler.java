package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.SupplierInvoiceReversed;

/** Handler của bộ hạch toán cho FA-ACQ-REV (ADR 0068): đảo hóa đơn mua tài sản, ảnh bút toán gốc; thẻ tài sản bị hủy cùng transaction. */
@Component
class FixedAssetPurchaseReversedPostingHandler extends PostingEventHandler {

    FixedAssetPurchaseReversedPostingHandler(PostingEngine engine) {
        super(SupplierInvoiceReversed.EVENT_TYPE_ASSET, SupplierInvoiceReversed.EVENT_CODE_ASSET, engine);
    }
}
