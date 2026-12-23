package vn.mep.accounting.internal.posting;

import org.springframework.stereotype.Component;
import vn.mep.purchasing.events.FixedAssetPurchased;

/** Handler của bộ hạch toán cho FA-ACQ (thiết kế GĐ 2 mục 5.3): hóa đơn mua tài sản cố định; Nợ tài khoản nguyên giá của từng dòng, Nợ 1332 / Có 331, thẻ do {@code PurchasedAssetCards} tạo. */
@Component
class FixedAssetPurchasedPostingHandler extends PostingEventHandler {

    FixedAssetPurchasedPostingHandler(PostingEngine engine) {
        super(FixedAssetPurchased.EVENT_TYPE, FixedAssetPurchased.EVENT_CODE, engine);
    }
}
