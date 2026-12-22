package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.SupplierInvoiceRecorded;

/**
 * Handler của bộ hạch toán cho PUR-INV (ADR 0048, thiết kế GĐ 2 mục 5.3 và 10): hóa đơn mua hàng hóa được duyệt đủ cấp; Nợ 3388
 * theo giá tạm, Nợ 1331, chênh lệch giá vào tài khoản của nhóm hàng (phần còn tồn) và 632 (phần đã xuất) / Có 331 theo nhà cung
 * cấp (một khoản mở mỗi hóa đơn, mang hạn thanh toán). Hóa đơn sang {@code POSTED} qua cổng {@code DocumentPostingTarget} của
 * {@code purchasing}.
 */
@Component
class SupplierInvoiceRecordedPostingHandler extends PostingEventHandler {

    SupplierInvoiceRecordedPostingHandler(PostingEngine engine) {
        super(SupplierInvoiceRecorded.EVENT_TYPE, SupplierInvoiceRecorded.EVENT_CODE, engine);
    }
}
