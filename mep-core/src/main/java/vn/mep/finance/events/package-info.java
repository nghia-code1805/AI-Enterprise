/**
 * Sự kiện công khai của module <b>Tài chính</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: FIN-RCV ({@code CustomerPaymentReceived}), FIN-PAY ({@code SupplierPaymentMade}), FIN-SAL ({@code SalaryPaid}).
 * <p>
 * Tên record là dự kiến, chốt khi làm GĐ 1; bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.finance.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
