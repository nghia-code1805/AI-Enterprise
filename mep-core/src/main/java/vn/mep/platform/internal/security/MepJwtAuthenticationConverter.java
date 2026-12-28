package vn.mep.platform.internal.security;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đổi JWT đã kiểm chứng (chữ ký, issuer, audience, hạn) thành {@link MepAuthenticationToken}.
 * <p>
 * Tenant (qua {@link TenantResolver}, ADR 0024) và người dùng chỉ đến từ claim {@code tenant_id} và {@code sub} (ADR 0013), cả hai phải đúng dạng UUID.
 * Token có {@code tenant_id} (token người dùng) chỉ được nhận khi {@code azp} nằm trong
 * {@code mep.security.user-clients}. Token không có {@code tenant_id} chỉ được nhận khi {@code azp} là client dịch vụ đã khai ở
 * {@code mep.security.service-clients}; khi đó principal là {@link ServiceClient}, không có tenant, và không chịu danh sách
 * client người dùng. Mọi trường hợp
 * còn lại ném {@link InvalidBearerTokenException}: filter của resource server trả 401 {@code invalid_token}, thay vì
 * 500 hay chạy tiếp thiếu tenant. Mô tả lỗi và log không chép giá trị claim.
 * <p>
 * Quyền của người dùng được nạp qua {@link PermissionResolver} <b>bên trong</b> {@link TenantContext} của tenant và
 * người dùng đó, để bản đọc database chạy dưới RLS.
 */
final class MepJwtAuthenticationConverter implements Converter<Jwt, MepAuthenticationToken> {

    private static final Logger log = LoggerFactory.getLogger(MepJwtAuthenticationConverter.class);

    /** Độ lệch đồng hồ cho phép khi so {@code auth_time} với giờ lõi, bằng bộ kiểm hạn token ({@code MepJwtValidators}). */
    private static final long CLOCK_SKEW_SECONDS = 30;

    // Mô tả lỗi viết tiếng Anh ASCII theo quy ước ở Javadoc của gói (đi nguyên vào WWW-Authenticate, RFC 6750); lý do
    // bằng tiếng Việt ghi ở log, xem reject.
    private static final String INVALID_TENANT = "Token has a missing or invalid tenant_id claim";
    private static final String INVALID_SUBJECT = "Token has a missing or invalid sub claim";
    private static final String RESERVED_SUBJECT = "Token has a reserved sub claim";
    private static final String UNKNOWN_USER_CLIENT = "Token is not from a client allowed to issue user tokens";
    private static final String UNKNOWN_CLIENT = "Token has no tenant_id and is not from a known service client";

    private final TenantResolver tenantResolver = new TenantResolver();
    private final PermissionResolver permissionResolver;
    private final Map<String, List<String>> serviceClients;
    private final Set<String> userClients;
    private final MepSecurityProperties.Mfa mfa;
    private final Clock clock;

    MepJwtAuthenticationConverter(
            PermissionResolver permissionResolver, MepSecurityProperties properties, Clock clock) {
        this.permissionResolver = permissionResolver;
        this.mfa = properties.mfa();
        this.clock = clock;
        this.serviceClients = properties.serviceClients();
        this.userClients = Set.copyOf(properties.userClients());
    }

    @Override
    public MepAuthenticationToken convert(Jwt jwt) {
        if (!tenantResolver.hasTenant(jwt)) {
            return serviceClientOf(jwt);
        }
        return userOf(jwt);
    }

    private MepAuthenticationToken userOf(Jwt jwt) {
        UUID tenantId = tenantResolver.resolve(jwt);
        if (tenantId == null) {
            throw reject("claim tenant_id rỗng hoặc không phải UUID", INVALID_TENANT);
        }
        UUID userId = UuidClaim.parse(jwt.getClaims().get("sub"));
        if (userId == null) {
            throw reject("claim sub thiếu hoặc không phải UUID", INVALID_SUBJECT);
        }
        if (userId.equals(TenantContext.SYSTEM_USER_ID)) {
            // Người dùng hệ thống là danh tính của job và migration; token của người thật không được mang UUID đó.
            throw reject("claim sub trùng người dùng hệ thống", RESERVED_SUBJECT);
        }
        // Chỉ client giao diện (mep-web, và mep-dev-cli ở dev) được cấp token người dùng: một client khác của realm
        // (kể cả client dịch vụ) mà mapper gắn được tenant_id cũng không thành người dùng của lõi. Thiếu azp hoặc azp
        // không phải chuỗi cũng bị từ chối. Không ghi giá trị azp vào log hay mô tả lỗi: nó do realm cấp nhưng vẫn là
        // dữ liệu ngoài.
        if (!(jwt.getClaims().get("azp") instanceof String clientId) || !userClients.contains(clientId)) {
            throw reject(
                    "token có tenant_id nhưng azp thiếu hoặc không nằm trong mep.security.user-clients",
                    UNKNOWN_USER_CLIENT);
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
        Instant mfaValidUntil = mfa.enabled() ? mfaValidUntil(jwt) : null;
        return new MepAuthenticationToken(
                new CurrentUser(userId, tenantId, username, displayName, grants),
                !mfa.enabled() || mfaValidUntil != null,
                mfaValidUntil);
    }

    /**
     * Token của request đã qua đăng nhập hai lớp (ADR 0023, mục 3): {@code acr} bằng mức cấu hình và lần đăng nhập gốc
     * ({@code auth_time}; refresh token giữ nguyên nó) không quá {@code max-age}. Thiếu {@code auth_time}, hoặc ở tương lai quá
     * độ lệch đồng hồ cho phép ({@value #CLOCK_SKEW_SECONDS} giây, như bộ kiểm hạn của token), là chưa thỏa. Tắt MFA (chỉ dev) thì
     * luôn thỏa. Trả thời điểm hết hiệu lực, null là chưa thỏa. Tính ở mỗi request từ chính token này, không đi qua cache quyền.
     */
    private @Nullable Instant mfaValidUntil(Jwt jwt) {
        if (!(jwt.getClaims().get("acr") instanceof String acr) || !mfa.acr().equals(acr)) {
            return null;
        }
        Instant authTime = authTimeOf(jwt.getClaims().get("auth_time"));
        if (authTime == null) {
            return null;
        }
        Instant now = clock.instant();
        if (authTime.isAfter(now.plusSeconds(CLOCK_SKEW_SECONDS))) {
            return null;
        }
        Instant validUntil = authTime.plus(mfa.maxAge());
        return now.isAfter(validUntil) ? null : validUntil;
    }

    private static @Nullable Instant authTimeOf(@Nullable Object claim) {
        if (claim instanceof Instant instant) {
            return instant;
        }
        if (claim instanceof Number seconds) {
            return Instant.ofEpochSecond(seconds.longValue());
        }
        return null;
    }

    private MepAuthenticationToken serviceClientOf(Jwt jwt) {
        if (jwt.getClaims().get("azp") instanceof String clientId) {
            List<String> permissions = serviceClients.get(clientId);
            if (permissions != null) {
                return new MepAuthenticationToken(new ServiceClient(clientId, Set.copyOf(permissions)));
            }
        }
        throw reject(
                "token không có claim tenant_id và azp không phải client dịch vụ khai ở mep.security.service-clients",
                UNKNOWN_CLIENT);
    }

    private static @Nullable String textClaim(Jwt jwt, String name) {
        return jwt.getClaims().get(name) instanceof String text && !text.isBlank() ? text : null;
    }

    /**
     * Ghi lý do tiếng Việt vào log rồi dựng ngoại lệ với mô tả ASCII cho header. Token đến được đây đã qua chữ ký, issuer,
     * audience và hạn, nên claim hỏng là lỗi cấu hình realm hoặc client, đáng ở mức WARN. Cả hai chuỗi không chứa giá
     * trị claim.
     */
    private static InvalidBearerTokenException reject(String reason, String description) {
        log.warn("Từ chối token đã ký đúng: {}", reason);
        return new InvalidBearerTokenException(description);
    }
}
