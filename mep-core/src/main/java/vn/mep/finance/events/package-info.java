/**
 * Sự kiện công khai của module <b>Tài chính</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: FIN-RCV ({@code CustomerPaymentReceived}, đã có, ADR 0035), FIN-PAY ({@code SupplierPaymentMade}) và
 * FIN-SAL ({@code SalaryPaid}).
 * <p>
 * Tên record FIN-PAY và FIN-SAL là dự kiến, chốt khi làm; bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.finance.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
