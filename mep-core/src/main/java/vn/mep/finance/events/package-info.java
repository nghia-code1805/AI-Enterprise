/**
 * Sự kiện công khai của module <b>Tài chính</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: FIN-RCV ({@code CustomerPaymentReceived}, ADR 0035), FIN-PAY ({@code SupplierPaymentMade}, ADR 0036), FIN-SAL
 * ({@code SalaryPaid}, ADR 0059), FIN-SAL-RET ({@code SalaryReturned}, ADR 0067), FIN-SUP-REF ({@code SupplierRefunded}, ADR 0068), FIN-CUS-REF ({@code CustomerRefunded}, ADR
 * 0069), FIN-TAX ({@code TaxPaid}, ADR 0071), và hai sự kiện của phiếu đảo FIN-RCV-REV ({@code ReceiptReversed}), FIN-PAY-REV
 * ({@code PaymentReversed}, ADR 0067). Bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.finance.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
