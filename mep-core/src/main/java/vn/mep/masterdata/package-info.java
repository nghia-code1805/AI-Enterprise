/**
 * <b>Dữ liệu chủ</b> – schema PostgreSQL {@code md}, làm ở GĐ 0.
 * <p>
 * Cơ cấu tổ chức, khách hàng, nhà cung cấp, liên kết khách hàng – nhà cung cấp để bù trừ công nợ, mặt hàng (kèm nhóm hạch toán), đơn vị tính và quy đổi, kho và vị trí.
 * <p>
 * Chứng từ chính: —.<br>
 * Bảng đã có (ADR 0028): {@code org_unit, uom, warehouse, location, customer, supplier, item, uom_conversion, customer_supplier_link}.<br>
 * Bảng làm tiếp: {@code customer_bank_account, supplier_bank_account}.<br>
 * Gói con đã có (trong {@code internal}): org (cây tổ chức, cài {@code OrgUnitDirectory} cho platform), uom, warehouse (kho và vị trí), partner (khách hàng, nhà cung cấp và liên kết bù trừ, có duyệt), item (mặt hàng và quy đổi đơn vị tính).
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
