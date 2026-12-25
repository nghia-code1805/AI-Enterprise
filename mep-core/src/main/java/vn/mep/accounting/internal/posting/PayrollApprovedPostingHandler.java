package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.hr.events.PayrollApproved;

/**
 * Handler của bộ hạch toán cho HR-PAY: lương phải trả của bảng lương đã duyệt. Nợ tài khoản chi phí / Có 334 (ADR 0058). Bảng lương sang {@code POSTED} qua cổng của {@code hr} khi đủ hai bút toán.
 */
@Component
class PayrollApprovedPostingHandler extends PostingEventHandler {

    PayrollApprovedPostingHandler(PostingEngine engine) {
        super(PayrollApproved.EVENT_TYPE, PayrollApproved.EVENT_CODE, engine);
    }
}
