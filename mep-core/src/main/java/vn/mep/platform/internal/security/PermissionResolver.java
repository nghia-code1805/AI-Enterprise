package vn.mep.platform.internal.security;

import java.util.Set;
import java.util.UUID;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Nạp các quyền của một người dùng trong một tenant (mục 10.1). Keycloak chỉ xác thực, quyền nghiệp vụ và phạm vi
 * đơn vị ở lõi (ADR 0013). Nguồn chính là bảng {@code plt} ({@link DatabasePermissionResolver}, ADR 0020); bản đọc
 * cấu hình ({@link StaticPermissionResolver}, cho dev/test) được hợp thêm khi có {@code static-grants}.
 * <p>
 * {@link #grantsOf} được gọi <b>bên trong</b> {@code TenantContext} của tenant và người dùng đó nhưng ngoài
 * transaction, nên bản đọc database tự mở transaction (biến phiên RLS do transaction đặt) mà không tự mở phạm vi tenant.
 */
public interface PermissionResolver {

    /** Các quyền của người dùng; rỗng khi chưa được cấp quyền nào. */
    Set<PermissionGrant> grantsOf(UUID tenantId, UUID userId);
}
