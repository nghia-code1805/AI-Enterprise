/**
 * Sổ tenant (ADR 0021): {@code plt.tenant} (doanh nghiệp thuê, trạng thái hoạt động), đăng ký và đổi trạng thái qua hàm
 * {@code SECURITY DEFINER} cho bên vận hành SaaS ({@code /api/operator/tenants}, quyền {@code operator.*} của client dịch
 * vụ), danh sách tenant cho job ({@code TenantDirectory}), kiểm trạng thái ở mỗi request ({@code TenantStatusChecker}) và
 * khởi tạo tenant mới ở worker (vai trò mẫu, quản trị viên đầu tiên).
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.tenant;

import org.jspecify.annotations.NullMarked;
