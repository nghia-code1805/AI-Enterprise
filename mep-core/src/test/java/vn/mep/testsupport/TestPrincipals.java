package vn.mep.testsupport;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Dựng principal đăng nhập của lõi ({@code MepAuthenticationToken} mang {@code CurrentUser}) cho test dựng request bằng
 * {@code SecurityMockMvcRequestPostProcessors.authentication(...)} hoặc gắn thẳng vào {@code SecurityContext}, không qua JWT
 * và không qua {@code PermissionResolver}: quyền là danh sách mã ghi tại chỗ, mỗi quyền áp cho toàn tenant. Một nơi duy nhất
 * thay cho các bản chép ở từng IT; không đụng cấu hình context Spring.
 */
public final class TestPrincipals {

    private TestPrincipals() {}

    /** Người dùng {@code userId} của {@code tenantId} với đúng các mã quyền {@code permissions}. */
    public static MepAuthenticationToken user(UUID tenantId, UUID userId, Set<String> permissions) {
        Set<PermissionGrant> grants = permissions.stream()
                .map(permission -> new PermissionGrant(permission, null))
                .collect(Collectors.toUnmodifiableSet());
        return new MepAuthenticationToken(new CurrentUser(userId, tenantId, "user-" + userId, "user", grants));
    }

    /**
     * Như {@link #user(UUID, UUID, Set)} nhưng token của request <b>chưa</b> qua đăng nhập hai lớp ({@code mfaSatisfied = false},
     * ADR 0023): quyền cần MFA ra 401 step-up. Các constructor khác của {@code TestPrincipals} coi như đã qua MFA.
     */
    public static MepAuthenticationToken userWithoutMfa(UUID tenantId, UUID userId, String... permissions) {
        MepAuthenticationToken token = user(tenantId, userId, Set.of(permissions));
        return new MepAuthenticationToken((CurrentUser) token.getPrincipal(), false);
    }

    /** Như {@link #user(UUID, UUID, Set)}, quyền liệt kê trực tiếp. */
    public static MepAuthenticationToken user(UUID tenantId, UUID userId, String... permissions) {
        return user(tenantId, userId, Set.of(permissions));
    }

    /** Người dùng mới (id ngẫu nhiên) của {@code tenantId}: mỗi lần gọi là một người khác nhau. */
    public static MepAuthenticationToken newUser(UUID tenantId, String... permissions) {
        return user(tenantId, UUID.randomUUID(), permissions);
    }

    /** Như {@link #user(UUID, UUID, String...)} nhưng mọi quyền giao ở đơn vị {@code orgUnitId} (ADR 0074). */
    public static MepAuthenticationToken scopedUser(UUID tenantId, UUID userId, UUID orgUnitId, String... permissions) {
        Set<PermissionGrant> grants = Set.of(permissions).stream()
                .map(permission -> new PermissionGrant(permission, orgUnitId))
                .collect(Collectors.toUnmodifiableSet());
        return new MepAuthenticationToken(new CurrentUser(userId, tenantId, "user-" + userId, "user", grants));
    }

    /** {@code sub} của người dùng mà {@code token} đại diện. */
    public static UUID userIdOf(MepAuthenticationToken token) {
        return ((CurrentUser) token.getPrincipal()).userId();
    }
}
