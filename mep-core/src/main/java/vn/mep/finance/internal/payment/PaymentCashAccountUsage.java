package vn.mep.finance.internal.payment;

import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.finance.internal.cash.CashAccountUsage;
import vn.mep.platform.kernel.DocumentStatus;

/** Quỹ còn phiếu chi chưa ghi sổ thì chưa ngừng dùng được. */
@Component
class PaymentCashAccountUsage implements CashAccountUsage {

    private final PaymentRepository payments;

    PaymentCashAccountUsage(PaymentRepository payments) {
        this.payments = payments;
    }

    @Override
    public boolean hasUnpostedDocuments(UUID cashAccountId) {
        return payments.existsByCashAccountIdAndStatusNot(cashAccountId, DocumentStatus.POSTED);
    }
}
