/**
 * Xác thực và phân quyền của lõi (ADR 0013): kiểm JWT do Keycloak cấp, đổi claim thành principal của lõi
 * ({@code CurrentUser} hoặc {@code ServiceClient}), nạp quyền, và filter đặt {@code TenantContext} theo tenant trong
 * token cho cả request.
 * <p>
 * Đây là gói duy nhất ngoài job worker được mở phạm vi {@code TenantContext}
 * (quy tắc {@code TENANT_SCOPE_ONLY_IN_ENTRY_POINTS}): tenant của request chỉ đến từ claim của JWT đã kiểm chứng.
 * <p>
 * Nội bộ module <b>Nền tảng</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.security;

import org.jspecify.annotations.NullMarked;
