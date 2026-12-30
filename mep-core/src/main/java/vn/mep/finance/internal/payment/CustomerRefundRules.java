package vn.mep.finance.internal.payment;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.finance.PartnerBalances;
import vn.mep.finance.PartnerBalances.Side;
import vn.mep.finance.events.CustomerPaymentReceived;
import vn.mep.finance.events.CustomerRefunded;
import vn.mep.finance.events.SupplierPaymentMade;
import vn.mep.finance.internal.PartnerDebts;
import vn.mep.finance.internal.cash.CashAccount;

/**
 * Luật riêng của phiếu chi trả tiền khách hàng (ADR 0069): mỗi dòng trỏ một khoản doanh nghiệp đang nợ khách, tổng các dòng bằng đúng số chi, không
 * dòng nào vượt số còn chi được ({@link PartnerDebts}).
 */
@Component
class CustomerRefundRules {

    static final String RECEIPT = CustomerPaymentReceived.DOCUMENT_TYPE;
    static final String SALES_RETURN = "SALES_RETURN";

    private final PartnerDebts debts;

    CustomerRefundRules(PartnerDebts debts) {
        this.debts = debts;
    }

    /** Khách còn nợ khoản khác thì nhắc, không chặn (TK-151). */
    List<String> warningsOf(Payment payment) {
        BigDecimal debt = debts.total(Side.CUSTOMER_DEBT, customerOf(payment));
        return debt.signum() == 0
                ? List.of()
                : List.of("Khách hàng này đang còn nợ doanh nghiệp " + debt.toPlainString()
                        + " đồng. Có thể khớp công nợ thay cho trả tiền.");
    }

    CustomerRefunded event(Payment payment, CashAccount cashAccount) {
        return new CustomerRefunded(
                SupplierPaymentMade.DOCUMENT_TYPE,
                payment.requireId(),
                payment.getDocNo(),
                payment.getDocDate(),
                payment.getOrgUnitId(),
                customerOf(payment),
                payment.getCashAccountId(),
                cashAccount.getLedgerAccountCode(),
                payment.getAmount(),
                PaymentService.settled(payment, RECEIPT),
                PaymentService.settled(payment, SALES_RETURN),
                PaymentService.settled(payment, PaymentService.JOURNAL_VOUCHER),
                List.of(),
                PaymentService.settled(payment, PartnerBalances.OPEN_ITEM));
    }

    private static UUID customerOf(Payment payment) {
        return Objects.requireNonNull(payment.getCustomerId(), "customerId");
    }
}
