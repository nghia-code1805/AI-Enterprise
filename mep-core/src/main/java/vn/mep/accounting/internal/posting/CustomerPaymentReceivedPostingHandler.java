package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.finance.events.CustomerPaymentReceived;

/**
 * Handler của bộ hạch toán cho FIN-RCV (ADR 0033, ADR 0035): phiếu thu tiền khách hàng được duyệt đủ cấp. Sự kiện
 * {@code fin.CustomerPaymentReceived} mang số hiệu tài khoản của quỹ, số tiền, khách hàng và các chứng từ công nợ được đóng; quy
 * tắc mặc định ({@link DefaultPostingRules}) ghi Nợ tài khoản quỹ / Có 131. Phiếu thu sang {@code POSTED} qua cổng
 * {@code DocumentPostingTarget} của {@code finance}.
 * <p>
 * Chỉ dùng hằng loại sự kiện và mã sự kiện của {@code finance.events.CustomerPaymentReceived} (chiều phụ thuộc đã khai); handler
 * đọc JSON thô theo đường dẫn trường của quy tắc nên không cần kiểu record.
 */
@Component
class CustomerPaymentReceivedPostingHandler extends PostingEventHandler {

    CustomerPaymentReceivedPostingHandler(PostingEngine engine) {
        super(CustomerPaymentReceived.EVENT_TYPE, CustomerPaymentReceived.EVENT_CODE, engine);
    }
}
