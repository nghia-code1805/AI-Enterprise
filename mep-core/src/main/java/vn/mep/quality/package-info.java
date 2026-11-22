/**
 * <b>Chất lượng</b> – schema PostgreSQL {@code qms}, làm ở GĐ 3.
 * <p>
 * Tiêu chuẩn kiểm tra theo mặt hàng; kiểm tra đầu vào (IQC), trong quá trình, thành phẩm; xử lý hàng không phù hợp (NCR).
 * <p>
 * Chứng từ chính: phiếu kiểm tra, phiếu xử lý lỗi (NCR).<br>
 * Bảng dữ liệu cốt lõi: {@code inspection_plan, inspection, ncr}.<br>
 * Gói con (trong {@code internal}): inspection, ncr.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(displayName = "Chất lượng")
@NullMarked
package vn.mep.quality;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
