/**
 * Cài đặt của từng tenant ({@code plt.tenant_setting}, ADR 0022): khóa do code định nghĩa ({@link
 * vn.mep.platform.internal.setting.TenantSettingKey}), giá trị là chuỗi, đổi qua {@code /api/tenant-settings}. Hiện chỉ có
 * công tắc bật ngoại lệ tách nhiệm của Giám đốc.
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.setting;

import org.jspecify.annotations.NullMarked;
