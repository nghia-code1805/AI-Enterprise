package vn.mep.finance.internal.receipt;

import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.finance.internal.cash.CashAccountUsage;
import vn.mep.platform.kernel.DocumentStatus;

/** Quỹ còn phiếu thu chưa ghi sổ thì chưa ngừng dùng được. */
@Component
class ReceiptCashAccountUsage implements CashAccountUsage {

    private final ReceiptRepository receipts;

    ReceiptCashAccountUsage(ReceiptRepository receipts) {
        this.receipts = receipts;
    }

    @Override
    public boolean hasUnpostedDocuments(UUID cashAccountId) {
        return receipts.existsByCashAccountIdAndStatusNot(cashAccountId, DocumentStatus.POSTED);
    }
}
