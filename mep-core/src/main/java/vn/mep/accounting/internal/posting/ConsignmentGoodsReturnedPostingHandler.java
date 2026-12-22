package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.inventory.events.StockTransferred;

/**
 * Handler của bộ hạch toán cho INV-CSG-IN (ADR 0046, thiết kế GĐ 2 mục 10): phiếu chuyển kho đã ghi sổ, kho hàng gửi bán về kho thường; Nợ tài khoản của nhóm / Có 157. Sự kiện mang giá trị
 * theo nhóm hạch toán ({@code byGroup}); phiếu kho đã {@code POSTED} từ lúc duyệt nên không có cổng
 * {@code DocumentPostingTarget}.
 */
@Component
class ConsignmentGoodsReturnedPostingHandler extends PostingEventHandler {

    ConsignmentGoodsReturnedPostingHandler(PostingEngine engine) {
        super(StockTransferred.EVENT_TYPE_CONSIGNMENT_IN, StockTransferred.EVENT_CODE_CONSIGNMENT_IN, engine);
    }
}
