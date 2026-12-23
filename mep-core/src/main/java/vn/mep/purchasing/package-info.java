/**
 * <b>Mua hàng</b> – schema PostgreSQL {@code pur}, làm ở GĐ 2.
 * <p>
 * Đề nghị mua, báo giá nhà cung cấp, đơn mua, đối chiếu 3 chiều PO – phiếu nhập – hóa đơn, đánh giá nhà cung cấp.
 * <p>
 * Chứng từ chính: đề nghị mua, đơn mua, hóa đơn mua vào.<br>
 * Bảng dữ liệu cốt lõi: {@code requisition, rfq, purchase_order, purchase_order_line, receipt_line, supplier_invoice}.<br>
 * Gói con (trong {@code internal}): setting (cài đặt mua hàng), requisition (đề nghị mua), order (đơn mua và nguồn phiếu nhập
 * kho), receipt (dòng nhận hàng), supplierinvoice (hóa đơn mua vào: hàng hóa, dịch vụ, tài sản), rfq (yêu cầu báo giá).
 * <p>
 * Phụ thuộc {@code inventory} (cổng {@code StockMoveSource}, {@code InventoryApi.adjustCost}) và {@code inventory :: events}
 * ({@code GroupAmounts}): thiết kế GĐ 2 mục 2.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Mua hàng",
        allowedDependencies = {"platform", "platform :: kernel", "masterdata", "inventory", "inventory :: events"})
@NullMarked
package vn.mep.purchasing;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
