package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.manufacturing.events.ProductionStockMoved;

/**
 * Handler của bộ hạch toán cho MFG-SCR-REV: đảo phiếu nhập phế liệu. Nợ 154 theo lệnh / Có tài khoản của nhóm hàng
 * (thiết kế GĐ 3 mục 9.8). Phiếu kho đã {@code POSTED} từ lúc duyệt nên không có cổng {@code DocumentPostingTarget}.
 */
@Component
class ScrapRecoveryReversedPostingHandler extends PostingEventHandler {

    ScrapRecoveryReversedPostingHandler(PostingEngine engine) {
        super(ProductionStockMoved.EVENT_TYPE_SCRAP_REVERSAL, ProductionStockMoved.EVENT_CODE_SCRAP_REVERSAL, engine);
    }
}
