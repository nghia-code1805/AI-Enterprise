package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.manufacturing.events.ProductionStockMoved;

/**
 * Handler của bộ hạch toán cho MFG-RET: trả nguyên vật liệu của lệnh về kho, hoặc đảo phiếu xuất. Nợ tài khoản của nhóm hàng / Có 621 theo lệnh
 * (thiết kế GĐ 3 mục 9.8). Phiếu kho đã {@code POSTED} từ lúc duyệt nên không có cổng {@code DocumentPostingTarget}.
 */
@Component
class MaterialReturnedPostingHandler extends PostingEventHandler {

    MaterialReturnedPostingHandler(PostingEngine engine) {
        super(ProductionStockMoved.EVENT_TYPE_RETURN, ProductionStockMoved.EVENT_CODE_RETURN, engine);
    }
}
