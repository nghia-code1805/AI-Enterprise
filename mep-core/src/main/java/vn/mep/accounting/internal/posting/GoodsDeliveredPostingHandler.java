package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.sales.events.GoodsDelivered;

/**
 * Handler của bộ hạch toán cho SAL-DLV (ADR 0048, thiết kế GĐ 2 mục 6.4 và 10): phiếu xuất bán đã ghi sổ; Nợ 632 giá vốn / Có
 * tài khoản của nhóm hàng (xuất từ kho thường) và Có 157 (xuất từ kho hàng gửi bán). Phiếu kho đã {@code POSTED} từ lúc duyệt
 * nên không có cổng {@code DocumentPostingTarget}.
 */
@Component
class GoodsDeliveredPostingHandler extends PostingEventHandler {

    GoodsDeliveredPostingHandler(PostingEngine engine) {
        super(GoodsDelivered.EVENT_TYPE, GoodsDelivered.EVENT_CODE, engine);
    }
}
