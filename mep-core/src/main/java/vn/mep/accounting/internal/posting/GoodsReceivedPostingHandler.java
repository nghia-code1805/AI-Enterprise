package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.GoodsReceived;

/**
 * Handler của bộ hạch toán cho PUR-GR (ADR 0048, thiết kế GĐ 2 mục 5.2 và 10): phiếu nhập mua đã ghi sổ; Nợ tài khoản của nhóm
 * hàng theo giá tạm của đơn mua / Có 3388 hàng về chưa có hóa đơn. Phiếu kho đã {@code POSTED} từ lúc duyệt nên không có cổng
 * {@code DocumentPostingTarget}.
 */
@Component
class GoodsReceivedPostingHandler extends PostingEventHandler {

    GoodsReceivedPostingHandler(PostingEngine engine) {
        super(GoodsReceived.EVENT_TYPE, GoodsReceived.EVENT_CODE, engine);
    }
}
