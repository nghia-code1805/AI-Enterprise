/**
 * Sự kiện công khai của module <b>Mua hàng</b> (record bất biến, phát khi chứng từ được duyệt).
 * <p>
 * Sự kiện hạch toán: PUR-GR ({@code GoodsReceived}), PUR-INV ({@code SupplierInvoiceRecorded}), PUR-SVC ({@code ServiceInvoiceRecorded}), FA-ACQ ({@code FixedAssetPurchased}).
 * <p>
 * Tên record là dự kiến, chốt khi làm GĐ 2; bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
package vn.mep.purchasing.events;

import org.springframework.modulith.NamedInterface;
