/**
 * <b>Báo cáo &amp; phân tích</b> – schema PostgreSQL {@code bi}, làm ở GĐ 5.
 * <p>
 * Chỉ đọc: doanh thu, biên lợi nhuận theo sản phẩm, vòng quay tồn kho, tỷ lệ phế phẩm, chi phí nhân công trên sản phẩm, dòng tiền. DataSource trỏ bản sao chỉ đọc.
 * <p>
 * Chứng từ chính: —.<br>
 * Bảng dữ liệu cốt lõi: {@code bảng tổng hợp, materialized view}.<br>
 * Gói con (trong {@code internal}): dashboard, report.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(displayName = "Báo cáo & phân tích")
@NullMarked
package vn.mep.reporting;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
