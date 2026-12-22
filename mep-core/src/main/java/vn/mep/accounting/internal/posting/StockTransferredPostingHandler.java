package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.inventory.events.StockTransferred;

/**
 * Handler của bộ hạch toán cho INV-TRF (ADR 0046, thiết kế GĐ 2 mục 10): phiếu chuyển kho đã ghi sổ, hai kho thường khác đơn vị; Nợ tài khoản của nhóm ở đơn vị đến / Có tài khoản của nhóm ở đơn vị đi. Sự kiện mang giá trị
 * theo nhóm hạch toán ({@code byGroup}); phiếu kho đã {@code POSTED} từ lúc duyệt nên không có cổng
 * {@code DocumentPostingTarget}.
 */
@Component
class StockTransferredPostingHandler extends PostingEventHandler {

    StockTransferredPostingHandler(PostingEngine engine) {
        super(StockTransferred.EVENT_TYPE_TRANSFER, StockTransferred.EVENT_CODE_TRANSFER, engine);
    }
}
