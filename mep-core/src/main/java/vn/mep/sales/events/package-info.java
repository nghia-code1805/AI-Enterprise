/**
 * Sự kiện công khai của module <b>Bán hàng</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: SAL-DLV ({@code GoodsDelivered}), SAL-INV ({@code SalesInvoiceIssued}), SAL-RET ({@code SalesReturned}).
 * <p>
 * Tên record là dự kiến, chốt khi làm GĐ 2; bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.sales.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
