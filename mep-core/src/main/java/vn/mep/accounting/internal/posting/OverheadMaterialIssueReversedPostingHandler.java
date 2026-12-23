package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.inventory.events.OverheadMaterialIssued;

/** Handler của bộ hạch toán cho INV-OH-REV: phiếu xuất dùng chung bị đảo. */
@Component
class OverheadMaterialIssueReversedPostingHandler extends PostingEventHandler {

    OverheadMaterialIssueReversedPostingHandler(PostingEngine engine) {
        super(OverheadMaterialIssued.EVENT_TYPE_REVERSAL, OverheadMaterialIssued.EVENT_CODE_REVERSAL, engine);
    }
}
