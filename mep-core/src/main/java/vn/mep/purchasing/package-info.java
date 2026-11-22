/**
 * <b>Mua hàng</b> – schema PostgreSQL {@code pur}, làm ở GĐ 2.
 * <p>
 * Đề nghị mua, báo giá nhà cung cấp, đơn mua, đối chiếu 3 chiều PO – phiếu nhập – hóa đơn, đánh giá nhà cung cấp.
 * <p>
 * Chứng từ chính: đề nghị mua, đơn mua, hóa đơn mua vào.<br>
 * Bảng dữ liệu cốt lõi: {@code requisition, rfq, purchase_order, purchase_order_line, supplier_invoice}.<br>
 * Gói con (trong {@code internal}): requisition, rfq, order, supplierinvoice.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(displayName = "Mua hàng")
@NullMarked
package vn.mep.purchasing;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
