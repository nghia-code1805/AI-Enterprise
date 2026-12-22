package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.GoodsReceived;

/**
 * Handler của bộ hạch toán cho PUR-GR-REV (thiết kế GĐ 2 mục 5.2): phiếu đảo của phiếu nhập mua đã ghi sổ; Nợ 3388 / Có tài
 * khoản của nhóm hàng đúng số của phiếu gốc. Chỉ đảo được khi chưa dòng nào của phiếu gốc được lập hóa đơn.
 */
@Component
class GoodsReceiptReversedPostingHandler extends PostingEventHandler {

    GoodsReceiptReversedPostingHandler(PostingEngine engine) {
        super(GoodsReceived.EVENT_TYPE_REVERSAL, GoodsReceived.EVENT_CODE_REVERSAL, engine);
    }
}
