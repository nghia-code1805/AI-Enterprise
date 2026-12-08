/**
 * Người dùng, vai trò, quyền và phạm vi dữ liệu ở lõi (mục 10.1, ADR 0020): thực thể {@code plt.app_user}, {@code role},
 * {@code role_permission}, {@code user_role} (gắn {@code @AuditTrail}), danh mục quyền global {@code plt.permission}, dịch vụ
 * quản lý vai trò và giao vai trò, cảnh báo cặp việc cần tách nhiệm (mục 10.3), vai trò mẫu cho tenant mới và các endpoint
 * {@code /api/roles}, {@code /api/permissions}, {@code /api/users}. Việc nạp quyền lúc đăng nhập nằm ở
 * {@code internal.security} ({@code DatabasePermissionResolver}).
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.iam;

import org.jspecify.annotations.NullMarked;
