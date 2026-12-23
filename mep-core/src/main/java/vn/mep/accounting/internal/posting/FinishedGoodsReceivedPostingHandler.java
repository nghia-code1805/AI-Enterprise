package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.manufacturing.events.ProductionStockMoved;

/**
 * Handler của bộ hạch toán cho MFG-RCV: nhập kho sản phẩm của lệnh theo giá tạm tính. Nợ tài khoản của nhóm hàng / Có 154 theo lệnh
 * (thiết kế GĐ 3 mục 9.8). Phiếu kho đã {@code POSTED} từ lúc duyệt nên không có cổng {@code DocumentPostingTarget}.
 */
@Component
class FinishedGoodsReceivedPostingHandler extends PostingEventHandler {

    FinishedGoodsReceivedPostingHandler(PostingEngine engine) {
        super(ProductionStockMoved.EVENT_TYPE_RECEIPT, ProductionStockMoved.EVENT_CODE_RECEIPT, engine);
    }
}
