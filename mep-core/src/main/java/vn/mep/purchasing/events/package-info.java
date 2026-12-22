/**
 * Sự kiện công khai của module <b>Mua hàng</b> (record bất biến, phát khi chứng từ được duyệt hoặc phiếu nhập ghi sổ).
 * <p>
 * Sự kiện hạch toán: PUR-GR và PUR-GR-REV ({@link vn.mep.purchasing.events.GoodsReceived}), PUR-INV
 * ({@link vn.mep.purchasing.events.SupplierInvoiceRecorded}), GĐ 2 lát 2; PUR-SVC ({@code ServiceInvoiceRecorded}), FA-ACQ
 * ({@code FixedAssetPurchased}) làm ở lát 5. Bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.purchasing.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
