package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.manufacturing.events.ProductionStockMoved;

/**
 * Handler của bộ hạch toán cho MFG-ISS: xuất nguyên vật liệu cho lệnh sản xuất, hoặc đảo phiếu trả nguyên vật liệu. Nợ 621 theo lệnh / Có tài khoản của
 * nhóm hàng
 * (thiết kế GĐ 3 mục 9.8). Phiếu kho đã {@code POSTED} từ lúc duyệt nên không có cổng {@code DocumentPostingTarget}.
 */
@Component
class MaterialIssuedPostingHandler extends PostingEventHandler {

    MaterialIssuedPostingHandler(PostingEngine engine) {
        super(ProductionStockMoved.EVENT_TYPE_ISSUE, ProductionStockMoved.EVENT_CODE_ISSUE, engine);
    }
}
