package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.sales.events.GoodsDelivered;

/**
 * Handler của bộ hạch toán cho SAL-DLV-REV (thiết kế GĐ 2 mục 6.4): phiếu đảo của phiếu xuất bán đã ghi sổ; Nợ tài khoản của
 * nhóm hàng và Nợ 157 / Có 632 đúng số của phiếu gốc. Chỉ đảo được khi chưa dòng nào của phiếu gốc được lập hóa đơn bán.
 */
@Component
class GoodsDeliveryReversedPostingHandler extends PostingEventHandler {

    GoodsDeliveryReversedPostingHandler(PostingEngine engine) {
        super(GoodsDelivered.EVENT_TYPE_REVERSAL, GoodsDelivered.EVENT_CODE_REVERSAL, engine);
    }
}
