package vn.mep.platform.internal.security;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đổi JWT đã kiểm chứng (chữ ký, issuer, audience, hạn) thành {@link MepAuthenticationToken}.
 * <p>
 * Tenant và người dùng chỉ đến từ claim {@code tenant_id} và {@code sub} (ADR 0013), cả hai phải đúng dạng UUID.
 * Token không có {@code tenant_id} chỉ được nhận khi {@code azp} là client dịch vụ đã khai ở
 * {@code mep.security.service-clients}; khi đó principal là {@link ServiceClient}, không có tenant. Mọi trường hợp
 * còn lại ném {@link InvalidBearerTokenException}: filter của resource server trả 401 {@code invalid_token}, thay vì
 * 500 hay chạy tiếp thiếu tenant. Thông điệp lỗi không chép giá trị claim.
 * <p>
 * Quyền của người dùng được nạp qua {@link PermissionResolver} <b>bên trong</b> {@link TenantContext} của tenant và
 * người dùng đó, để bản đọc database chạy dưới RLS.
 */
final class MepJwtAuthenticationConverter implements Converter<Jwt, MepAuthenticationToken> {

    private static final String TENANT_CLAIM = "tenant_id";

    /**
     * Dạng UUID chuẩn 8-4-4-4-12. {@link UUID#fromString} tự nó nhận cả dạng cụt như {@code 1-1-1-1-1}, nên kiểm
     * mẫu trước để claim lạ không lọt thành một UUID khác với chuỗi trong token.
     */
    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final PermissionResolver permissionResolver;
    private final Map<String, List<String>> serviceClients;

    MepJwtAuthenticationConverter(PermissionResolver permissionResolver, MepSecurityProperties properties) {
        this.permissionResolver = permissionResolver;
        this.serviceClients = properties.serviceClients();
    }

    @Override
    public MepAuthenticationToken convert(Jwt jwt) {
        Object tenantClaim = jwt.getClaims().get(TENANT_CLAIM);
        if (tenantClaim == null) {
            return serviceClientOf(jwt);
        }
        return userOf(jwt, tenantClaim);
    }

    private MepAuthenticationToken userOf(Jwt jwt, Object tenantClaim) {
        UUID tenantId = requireUuid(tenantClaim, TENANT_CLAIM);
        UUID userId = requireUuid(jwt.getClaims().get("sub"), "sub");
        if (userId.equals(TenantContext.SYSTEM_USER_ID)) {
            // Người dùng hệ thống là danh tính của job và migration; token của người thật không được mang UUID đó.
            throw invalid("Token mang danh tính người dùng hệ thống");
        }
        String username = textClaim(jwt, "preferred_username");
        if (username == null) {
            username = userId.toString();
        }
        String displayName = textClaim(jwt, "name");
        if (displayName == null) {
            displayName = username;
        }
        Set<PermissionGrant> grants =
                TenantContext.callAs(tenantId, userId, () -> permissionResolver.grantsOf(tenantId, userId));
        return new MepAuthenticationToken(new CurrentUser(userId, tenantId, username, displayName, grants));
    }

    private MepAuthenticationToken serviceClientOf(Jwt jwt) {
        if (jwt.getClaims().get("azp") instanceof String clientId) {
            List<String> permissions = serviceClients.get(clientId);
            if (permissions != null) {
                return new MepAuthenticationToken(new ServiceClient(clientId, Set.copyOf(permissions)));
            }
        }
        throw invalid("Token không có tenant_id và không thuộc client dịch vụ nào được khai báo");
    }

    private static UUID requireUuid(@Nullable Object claim, String name) {
        if (claim instanceof String text && UUID_FORMAT.matcher(text).matches()) {
            return UUID.fromString(text);
        }
        throw invalid("Token thiếu claim " + name + " hoặc claim không phải UUID");
    }

    private static @Nullable String textClaim(Jwt jwt, String name) {
        return jwt.getClaims().get(name) instanceof String text && !text.isBlank() ? text : null;
    }

    private static InvalidBearerTokenException invalid(String description) {
        return new InvalidBearerTokenException(description);
    }
}
