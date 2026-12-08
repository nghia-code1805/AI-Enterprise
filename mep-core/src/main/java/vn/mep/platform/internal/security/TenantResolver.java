package vn.mep.platform.internal.security;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Nơi <b>duy nhất</b> biến claim của token thành tenant (ADR 0024, mục 3). Hiện tenant đến từ claim {@code tenant_id}
 * do Keycloak đặt theo thuộc tính của người dùng; khi chuyển sang Keycloak Organizations thì chỉ lớp này đổi cách đọc.
 * <p>
 * Code khác (kể cả test) lấy tenant từ {@code CurrentUser} hoặc {@code TenantContext}, không đọc claim của token.
 * Lớp chỉ quyết định tenant là gì, không quyết định token có được nhận hay không: việc đó của
 * {@link MepJwtAuthenticationConverter}.
 */
final class TenantResolver {

    private static final String TENANT_CLAIM = "tenant_id";

    /** Token có mang tenant không: có thì là token người dùng, không thì chỉ có thể là client dịch vụ. */
    boolean hasTenant(Jwt jwt) {
        return jwt.getClaims().get(TENANT_CLAIM) != null;
    }

    /** Tenant của token, hoặc {@code null} khi claim rỗng hay sai dạng UUID (token đã bị từ chối ở bước trên nếu thiếu). */
    @Nullable
    UUID resolve(Jwt jwt) {
        return UuidClaim.parse(jwt.getClaims().get(TENANT_CLAIM));
    }
}
