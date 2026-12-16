package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.finance.events.SupplierPaymentMade;

/**
 * Handler của bộ hạch toán cho FIN-PAY (ADR 0033, ADR 0036): phiếu chi trả tiền nhà cung cấp được duyệt đủ cấp. Sự kiện
 * {@code fin.SupplierPaymentMade} mang số hiệu tài khoản của quỹ, số tiền, nhà cung cấp và các chứng từ công nợ được đóng; quy
 * tắc mặc định ({@link DefaultPostingRules}) ghi Nợ 331 / Có tài khoản quỹ. Phiếu chi sang {@code POSTED} qua cổng
 * {@code DocumentPostingTarget} của {@code finance}.
 */
@Component
class SupplierPaymentMadePostingHandler extends PostingEventHandler {

    SupplierPaymentMadePostingHandler(PostingEngine engine) {
        super(SupplierPaymentMade.EVENT_TYPE, SupplierPaymentMade.EVENT_CODE, engine);
    }
}
