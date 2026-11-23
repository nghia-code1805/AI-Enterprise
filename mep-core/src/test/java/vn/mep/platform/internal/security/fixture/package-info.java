/**
 * Lớp mẫu của test nằm trong gói {@code vn.mep.platform.internal.security}, chỗ duy nhất ngoài job worker được mở
 * phạm vi {@code TenantContext} (quy tắc {@code TENANT_SCOPE_ONLY_IN_ENTRY_POINTS}). Chỉ có trong test sources; gói
 * thật của filter bảo mật do mốc M3 tạo ở main.
 */
@NullMarked
package vn.mep.platform.internal.security.fixture;

import org.jspecify.annotations.NullMarked;
