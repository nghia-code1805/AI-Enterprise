/**
 * Hạ tầng truy cập database của module <b>Nền tảng</b>: transaction đặt biến phiên cho RLS và hai timeout,
 * cấu hình các giá trị đó, và kiểm role kết nối lúc khởi động ({@code DatabaseRoleGuard}).
 * <p>
 * Nội bộ module; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.persistence;

import org.jspecify.annotations.NullMarked;
