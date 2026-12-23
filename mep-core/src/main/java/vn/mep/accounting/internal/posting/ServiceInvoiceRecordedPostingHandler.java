package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.ServiceInvoiceRecorded;

/** Handler của bộ hạch toán cho PUR-SVC (thiết kế GĐ 2 mục 5.3): hóa đơn mua dịch vụ; Nợ tài khoản chi phí của từng dòng, Nợ 1331 / Có 331 theo nhà cung cấp. */
@Component
class ServiceInvoiceRecordedPostingHandler extends PostingEventHandler {

    ServiceInvoiceRecordedPostingHandler(PostingEngine engine) {
        super(ServiceInvoiceRecorded.EVENT_TYPE, ServiceInvoiceRecorded.EVENT_CODE, engine);
    }
}
