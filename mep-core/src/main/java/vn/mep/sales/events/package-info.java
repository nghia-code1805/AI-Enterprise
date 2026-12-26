/**
 * Sự kiện công khai của module <b>Bán hàng</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: SAL-DLV và SAL-DLV-REV ({@link vn.mep.sales.events.GoodsDelivered}, lát 3 của GĐ 2); SAL-INV
 * ({@code SalesInvoiceIssued}), SAL-INV-REV ({@code SalesInvoiceReplaced}), SAL-OTH
 * ({@code OtherIncomeInvoiced}) và SAL-RET ({@code SalesReturned}). Bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.sales.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
