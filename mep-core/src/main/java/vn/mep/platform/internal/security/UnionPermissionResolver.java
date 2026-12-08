package vn.mep.platform.internal.security;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Hợp quyền của hai nguồn: bảng {@code plt} ({@link DatabasePermissionResolver}) và cấu hình
 * {@code mep.security.static-grants} ({@link StaticPermissionResolver}, chỉ đặt ở profile {@code dev} và test). Môi trường
 * thật không đặt {@code static-grants} nên chỉ còn nguồn bảng; xem ADR 0020.
 */
final class UnionPermissionResolver implements PermissionResolver {

    private final PermissionResolver first;
    private final PermissionResolver second;

    UnionPermissionResolver(PermissionResolver first, PermissionResolver second) {
        this.first = first;
        this.second = second;
    }

    @Override
    public Set<PermissionGrant> grantsOf(UUID tenantId, UUID userId) {
        Set<PermissionGrant> all = new HashSet<>(first.grantsOf(tenantId, userId));
        all.addAll(second.grantsOf(tenantId, userId));
        return Set.copyOf(all);
    }
}
