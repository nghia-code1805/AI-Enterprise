package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.SupplierCreditNoteReversed;

/** Handler của bộ hạch toán cho PUR-CN-REV (ADR 0068): đảo chứng từ giảm công nợ, ảnh bút toán gốc. */
@Component
class SupplierCreditNoteReversedPostingHandler extends PostingEventHandler {

    SupplierCreditNoteReversedPostingHandler(PostingEngine engine) {
        super(SupplierCreditNoteReversed.EVENT_TYPE, SupplierCreditNoteReversed.EVENT_CODE, engine);
    }
}
