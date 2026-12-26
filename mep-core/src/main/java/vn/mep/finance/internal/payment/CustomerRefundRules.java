package vn.mep.finance.internal.payment;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.finance.events.CustomerPaymentReceived;
import vn.mep.finance.events.CustomerRefunded;
import vn.mep.finance.events.SupplierPaymentMade;
import vn.mep.finance.internal.CustomerRefunds;
import vn.mep.finance.internal.CustomerRefunds.Refundable;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Luật riêng của phiếu chi trả tiền khách hàng (ADR 0069): mỗi dòng trỏ một khoản doanh nghiệp đang nợ khách, tổng các dòng bằng đúng số chi, không
 * dòng nào vượt số còn chi được.
 */
@Component
class CustomerRefundRules {

    static final String RECEIPT = CustomerPaymentReceived.DOCUMENT_TYPE;
    static final String SALES_RETURN = "SALES_RETURN";
    static final String OPENING_BALANCE = "OPENING_BALANCE";

    /** Loại chứng từ có thể để lại số dư phải trả khách. */
    static final List<String> SETTLEABLE =
            List.of(RECEIPT, SALES_RETURN, PaymentService.JOURNAL_VOUCHER, OPENING_BALANCE);

    private final CustomerRefunds refunds;

    CustomerRefundRules(CustomerRefunds refunds) {
        this.refunds = refunds;
    }

    /** Khoản trả lại được, để chọn khi lập phiếu. */
    List<Refundable> refundable(UUID customerId) {
        return refunds.refundable(customerId, null).stream()
                .filter(credit -> SETTLEABLE.contains(credit.docType()))
                .toList();
    }

    /**
     * Kiểm từng dòng dưới khóa theo khách hàng; gọi lúc trình và mỗi lần duyệt. Khóa giữ tới hết transaction nên hai phiếu không cùng trả
     * một khoản.
     *
     * @throws BusinessException {@code REFUND_EXCEEDS_CREDIT}
     */
    void requireCovered(Payment payment) {
        UUID customerId = customerOf(payment);
        refunds.lock(customerId);
        Map<UUID, Refundable> credits = new HashMap<>();
        refunds.refundable(customerId, payment.requireId()).forEach(credit -> credits.put(credit.docId(), credit));
        List<FieldViolation> violations = new ArrayList<>();
        List<PaymentLine> lines = payment.sortedLines();
        for (int i = 0; i < lines.size(); i++) {
            PaymentLine line = lines.get(i);
            Refundable credit = credits.get(line.getSettleDocId());
            BigDecimal available = credit == null || !credit.docType().equals(line.getSettleDocType())
                    ? BigDecimal.ZERO
                    : credit.availableAmount();
            if (line.getAmount().compareTo(available) > 0) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].amount",
                        "Vượt số còn trả lại được " + available.toPlainString() + " của khoản này."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    FinanceErrorCode.REFUND_EXCEEDS_CREDIT,
                    "Số tiền trả vượt số doanh nghiệp đang nợ khách hàng.",
                    violations);
        }
    }

    /** Khách còn nợ khoản khác thì nhắc, không chặn (TK-151). */
    List<String> warningsOf(Payment payment) {
        BigDecimal debt = refunds.debtOf(customerOf(payment));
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
                PaymentService.settled(payment, OPENING_BALANCE));
    }

    private static UUID customerOf(Payment payment) {
        return Objects.requireNonNull(payment.getCustomerId(), "customerId");
    }
}
