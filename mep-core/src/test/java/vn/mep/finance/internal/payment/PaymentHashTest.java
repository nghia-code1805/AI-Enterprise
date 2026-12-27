package vn.mep.finance.internal.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Thêm loại phiếu chi (ADR 0059) không đổi nội dung băm của phiếu chi nhà cung cấp đã ghi sổ, nếu không job toàn vẹn báo nhầm. */
class PaymentHashTest {

    @Test
    void supplierPaymentsKeepTheHashedFieldsTheyWerePostedWith() {
        assertThat(hashed(payment(PaymentKind.SUPPLIER, null)))
                .extracting(Map::keySet)
                .asString()
                .doesNotContain("kind", "payroll", "customer");
        assertThat(hashed(payment(PaymentKind.CUSTOMER_REFUND, null)))
                .extracting(Map::keySet)
                .asString()
                .contains("kind", "customerId", "customerBankAccountId");
        assertThat(hashed(payment(PaymentKind.SALARY, new PaymentPayroll(UUID.randomUUID(), null, null))))
                .extracting(Map::keySet)
                .asString()
                .contains("kind", "payroll")
                .doesNotContain("taxLines");
        assertThat(hashed(payment(PaymentKind.TAX, null)))
                .extracting(Map::keySet)
                .asString()
                .contains("kind", "taxLines");
    }

    private static Map<?, ?> hashed(Payment payment) {
        return (Map<?, ?>) payment.contentForHash();
    }

    private static Payment payment(PaymentKind kind, @Nullable PaymentPayroll payroll) {
        return new Payment(
                new Payment.Header(
                        UUID.randomUUID(),
                        LocalDate.of(2027, 1, 31),
                        UUID.randomUUID(),
                        kind,
                        null,
                        kind == PaymentKind.CUSTOMER_REFUND ? UUID.randomUUID() : null,
                        "Người nhận",
                        null,
                        BigDecimal.TEN,
                        "Chi",
                        payroll),
                List.of());
    }
}
