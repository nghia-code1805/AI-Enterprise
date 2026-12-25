/**
 * <b>Báo cáo &amp; phân tích</b> – schema PostgreSQL {@code bi}, làm ở GĐ 5.
 * <p>
 * Chỉ đọc: doanh thu, biên lợi nhuận theo sản phẩm, vòng quay tồn kho, tỷ lệ phế phẩm, chi phí nhân công trên sản phẩm, dòng tiền. Đọc
 * qua {@code ReportingQueries} trên kết nối chỉ đọc (trỏ được sang bản sao), chỉ từ view của schema {@code bi}: view này được nối thẳng
 * bảng của module khác, ngoại lệ duy nhất của quy tắc không join chéo schema (ADR 0060).
 * <p>
 * Chứng từ chính: —.<br>
 * Dữ liệu cốt lõi: view chỉ đọc của {@code bi}.<br>
 * Gói con (trong {@code internal}): support.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Báo cáo & phân tích",
        allowedDependencies = {"platform", "platform :: kernel", "masterdata"})
@NullMarked
package vn.mep.reporting;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
