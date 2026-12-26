package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.SupplierCreditNoteRecorded;

/** Handler của bộ hạch toán cho PUR-CN (ADR 0068): giảm công nợ nhà cung cấp. */
@Component
class SupplierCreditNoteRecordedPostingHandler extends PostingEventHandler {

    SupplierCreditNoteRecordedPostingHandler(PostingEngine engine) {
        super(SupplierCreditNoteRecorded.EVENT_TYPE, SupplierCreditNoteRecorded.EVENT_CODE, engine);
    }
}
