package vn.mep.platform.kernel;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Người dùng đang đăng nhập của request hiện tại: danh tính lấy từ JWT đã kiểm chứng ({@code sub},
 * {@code tenant_id}, ADR 0013), quyền nạp ở lõi lúc xác thực (mục 10.1). Là principal của security context nên
 * module khác đọc qua {@link #current()} hay {@link #require()}, không tự đọc request.
 * <p>
 * Tenant và người dùng của transaction đi qua {@link TenantContext}, không qua lớp này: filter bảo mật đặt
 * {@code TenantContext} từ chính các giá trị ở đây.
 *
 * @param userId      {@code sub} của token
 * @param tenantId    {@code tenant_id} của token
 * @param username    tên đăng nhập ({@code preferred_username})
 * @param displayName tên hiển thị ({@code name}); rơi về tên đăng nhập khi token không có
 * @param grants      các quyền được cấp, kèm phạm vi đơn vị của từng lần cấp
 */
public record CurrentUser(
        UUID userId, UUID tenantId, String username, String displayName, Set<PermissionGrant> grants) {

    public CurrentUser {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(displayName, "displayName");
        grants = Set.copyOf(grants);
    }

    /** Có quyền này ở bất kỳ phạm vi nào (toàn tenant hay một đơn vị). Kiểm theo phạm vi đơn vị làm ở GĐ 0. */
    public boolean hasPermission(String permission) {
        return grants.stream().anyMatch(grant -> grant.permission().equals(permission));
    }

    /** Người dùng của request hiện tại; rỗng khi chưa xác thực hoặc principal không phải người dùng (client dịch vụ). */
    public static Optional<CurrentUser> current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
            return Optional.of(user);
        }
        return Optional.empty();
    }

    /**
     * Người dùng của request hiện tại, dùng ở chỗ nghiệp vụ không thể chạy khi thiếu người dùng đăng nhập.
     *
     * @throws IllegalStateException khi không có người dùng đăng nhập trong security context
     */
    public static CurrentUser require() {
        return current()
                .orElseThrow(
                        () -> new IllegalStateException(
                                "Không có người dùng đăng nhập trong phiên hiện tại: cần request đã xác thực bằng JWT của người dùng."));
    }
}
