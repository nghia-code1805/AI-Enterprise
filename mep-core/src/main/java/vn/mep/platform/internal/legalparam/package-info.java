/**
 * Tham số pháp lý có ngày hiệu lực (ADR 0006 và 0027): {@code plt.legal_param} (bảng dùng chung mọi tenant, chỉ thêm dòng), tra
 * theo ngày nghiệp vụ cho module khác qua {@code PlatformApi.legalParam}, đọc cho người dùng của tenant
 * ({@code /api/legal-params}, quyền {@code platform.legal-param:read}) và thêm dòng cho bên vận hành SaaS
 * ({@code /api/operator/legal-params}, quyền {@code operator.legal-param:create} của client dịch vụ, qua hàm
 * {@code SECURITY DEFINER}).
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.legalparam;

import org.jspecify.annotations.NullMarked;
