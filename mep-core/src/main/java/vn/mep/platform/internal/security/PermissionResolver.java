package vn.mep.platform.internal.security;

import java.util.Set;
import java.util.UUID;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Nạp các quyền của một người dùng trong một tenant (mục 10.1). Keycloak chỉ xác thực, quyền nghiệp vụ và phạm vi
 * đơn vị ở lõi (ADR 0013). Bản hiện có đọc cấu hình ({@link StaticPermissionResolver}, cho dev/test); GĐ 0 thay
 * bằng bản đọc bảng {@code plt.permission/role/role_permission/user_role}.
 * <p>
 * {@link #grantsOf} được gọi <b>bên trong</b> {@code TenantContext} của tenant và người dùng đó, nên bản đọc
 * database chạy được dưới RLS mà không tự mở phạm vi.
 */
public interface PermissionResolver {

    /** Các quyền của người dùng; rỗng khi chưa được cấp quyền nào. */
    Set<PermissionGrant> grantsOf(UUID tenantId, UUID userId);
}
