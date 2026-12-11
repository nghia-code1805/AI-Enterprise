/**
 * Nhập danh mục hàng loạt (ADR 0030, mục 11 đặc tả): tệp {@code .xlsx} hoặc {@code .csv} nạp vào vùng tạm
 * ({@code plt.import_batch}, {@code plt.import_row}), kiểm từng dòng, rồi ghi chính thức một lần hoặc hủy. {@code platform} giữ
 * lô, vùng tạm, đọc tệp, mẫu và API; từng loại danh mục do module làm chủ cài {@code vn.mep.platform.kernel.ImportTarget}.
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.importing;

import org.jspecify.annotations.NullMarked;
