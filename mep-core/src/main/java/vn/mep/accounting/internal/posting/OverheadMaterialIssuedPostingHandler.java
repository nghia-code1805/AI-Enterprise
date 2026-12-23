package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.inventory.events.OverheadMaterialIssued;

/** Handler của bộ hạch toán cho INV-OH (thiết kế GĐ 2 mục 4.7): phiếu xuất dùng chung; Nợ tài khoản chi phí của từng dòng / Có tài khoản của nhóm hàng. */
@Component
class OverheadMaterialIssuedPostingHandler extends PostingEventHandler {

    OverheadMaterialIssuedPostingHandler(PostingEngine engine) {
        super(OverheadMaterialIssued.EVENT_TYPE, OverheadMaterialIssued.EVENT_CODE, engine);
    }
}
