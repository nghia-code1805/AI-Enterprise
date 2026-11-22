/**
 * <b>Dữ liệu chủ</b> – schema PostgreSQL {@code md}, làm ở GĐ 0.
 * <p>
 * Cơ cấu tổ chức, khách hàng, nhà cung cấp, liên kết khách hàng – nhà cung cấp để bù trừ công nợ, mặt hàng (kèm nhóm hạch toán), đơn vị tính và quy đổi, kho và vị trí.
 * <p>
 * Chứng từ chính: —.<br>
 * Bảng dữ liệu cốt lõi: {@code org_unit, customer, supplier, customer_supplier_link, item, uom_conversion, warehouse, location}.<br>
 * Gói con (trong {@code internal}): org, customer, supplier, item, warehouse.
 * <p>
 * Chỉ được phụ thuộc: {@code platform}, {@code platform :: kernel}.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Dữ liệu chủ",
        allowedDependencies = {"platform", "platform :: kernel"})
@NullMarked
package vn.mep.masterdata;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
