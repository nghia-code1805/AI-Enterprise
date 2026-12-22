package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.inventory.events.StockTransferred;

/**
 * Handler của bộ hạch toán cho INV-CSG-OUT (ADR 0046, thiết kế GĐ 2 mục 10): phiếu chuyển kho đã ghi sổ, kho thường sang kho hàng gửi bán; Nợ 157 / Có tài khoản của nhóm. Sự kiện mang giá trị
 * theo nhóm hạch toán ({@code byGroup}); phiếu kho đã {@code POSTED} từ lúc duyệt nên không có cổng
 * {@code DocumentPostingTarget}.
 */
@Component
class ConsignmentGoodsSentPostingHandler extends PostingEventHandler {

    ConsignmentGoodsSentPostingHandler(PostingEngine engine) {
        super(StockTransferred.EVENT_TYPE_CONSIGNMENT_OUT, StockTransferred.EVENT_CODE_CONSIGNMENT_OUT, engine);
    }
}
