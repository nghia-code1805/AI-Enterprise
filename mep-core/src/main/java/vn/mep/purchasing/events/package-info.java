/**
 * Sự kiện công khai của module <b>Mua hàng</b> (record bất biến, phát khi chứng từ được duyệt hoặc phiếu nhập ghi sổ).
 * <p>
 * Sự kiện hạch toán: PUR-GR và PUR-GR-REV ({@link vn.mep.purchasing.events.GoodsReceived}), PUR-INV
 * ({@link vn.mep.purchasing.events.SupplierInvoiceRecorded}), GĐ 2 lát 2; PUR-SVC ({@code ServiceInvoiceRecorded}), FA-ACQ
 * ({@code FixedAssetPurchased}) làm ở lát 5. Đảo hóa đơn mua (ADR 0068): PUR-INV-REV, PUR-SVC-REV,
 * FA-ACQ-REV ({@link vn.mep.purchasing.events.SupplierInvoiceReversed}) và phần chia lại giá trị tồn PUR-REVAL
 * ({@link vn.mep.purchasing.events.PurchaseRevalued}). Trả hàng nhà cung cấp PUR-RET, PUR-RET-REV
 * ({@link vn.mep.purchasing.events.GoodsReturned}, {@link vn.mep.purchasing.events.GoodsReturnReversed}) và giảm công nợ PUR-CN, PUR-CN-REV
 * ({@link vn.mep.purchasing.events.SupplierCreditNoteRecorded}, {@link vn.mep.purchasing.events.SupplierCreditNoteReversed}). Bảng mã sự kiện ở docs/thuat-ngu.md.
 */
@NamedInterface("events")
@NullMarked
package vn.mep.purchasing.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
