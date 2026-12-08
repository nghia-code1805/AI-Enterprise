package vn.mep.platform.internal.security;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Quyền đọc từ cấu hình {@code mep.security.static-grants} (khóa là {@code sub} của người dùng, giá trị là danh sách mã
 * quyền). Chỉ dành cho dev/test: mỗi quyền áp cho toàn tenant ({@code orgUnitId} null) và không phân biệt tenant.
 * Từ GĐ 0 nguồn chính là bảng {@code plt} ({@link DatabasePermissionResolver}); nguồn này chỉ được hợp thêm.
 */
final class StaticPermissionResolver implements PermissionResolver {

    private final MepSecurityProperties properties;

    StaticPermissionResolver(MepSecurityProperties properties) {
        this.properties = properties;
    }

    @Override
    public Set<PermissionGrant> grantsOf(UUID tenantId, UUID userId) {
        List<String> permissions = properties.staticGrants().getOrDefault(userId, List.of());
        return permissions.stream()
                .map(permission -> new PermissionGrant(permission, null))
                .collect(Collectors.toUnmodifiableSet());
    }
}
