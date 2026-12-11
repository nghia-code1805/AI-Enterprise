package vn.mep.platform.internal.security;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cấu hình bảo mật của lõi (khóa {@code mep.security.*} trong {@code application.yml}).
 *
 * @param audience           audience bắt buộc có trong token ({@code aud}); token cấp cho client khác không gọi được lõi
 * @param corsAllowedOrigins origin của giao diện được gọi {@code /api/**} từ trình duyệt
 * @param permissionCacheTtl thời gian giữ quyền đã nạp của một người dùng trước khi nạp lại
 * @param staticGrants       quyền cấu hình sẵn theo {@code sub} của người dùng, cho dev/test (profile {@code dev}), hợp
 *                           thêm với quyền nạp từ bảng {@code plt}; môi trường thật không đặt
 * @param serviceClients     client dịch vụ được nhận khi token không có tenant: {@code azp} → các quyền của client đó
 * @param userClients        client được cấp token người dùng (token có {@code tenant_id}): {@code azp} của token phải nằm
 *                           trong danh sách này, kể cả khi thiếu {@code azp} (bị từ chối). Không bao giờ rỗng: cấu hình rỗng
 *                           làm lõi không khởi động, thay vì mở cho mọi client của realm (mặc định production
 *                           {@code mep-web}; profile {@code dev} thêm {@code mep-dev-cli}). Không áp cho token dịch vụ
 * @param jwkSetUri          nơi lấy khóa kiểm chữ ký, tùy chọn ({@code MEP_OIDC_JWK_SET_URI}; rỗng hoặc để trống là không
 *                           khai): có thì dùng thay cho {@code {issuer}/protocol/openid-connect/certs} (khi lõi gọi Keycloak
 *                           bằng tên mạng nội bộ còn token mang issuer công khai); {@code iss} vẫn phải bằng {@code issuer-uri}
 * @param mfa                đăng nhập hai lớp theo quyền (ADR 0023): mức {@code acr} và tuổi tối đa của lần đăng nhập
 */
@ConfigurationProperties("mep.security")
record MepSecurityProperties(
        String audience,
        @DefaultValue List<String> corsAllowedOrigins,
        Duration permissionCacheTtl,
        @DefaultValue Map<UUID, List<String>> staticGrants,
        @DefaultValue Map<String, List<String>> serviceClients,
        @DefaultValue List<String> userClients,
        @Nullable String jwkSetUri,
        @DefaultValue Mfa mfa) {

    /** Không khai {@code mep.security.mfa}: bật, mức {@code mep-mfa}, 15 phút (ADR 0023). */
    MepSecurityProperties(
            String audience,
            List<String> corsAllowedOrigins,
            Duration permissionCacheTtl,
            Map<UUID, List<String>> staticGrants,
            Map<String, List<String>> serviceClients,
            List<String> userClients,
            @Nullable String jwkSetUri) {
        this(
                audience,
                corsAllowedOrigins,
                permissionCacheTtl,
                staticGrants,
                serviceClients,
                userClients,
                jwkSetUri,
                Mfa.DEFAULT);
    }

    /**
     * Đăng nhập hai lớp theo quyền (ADR 0023).
     *
     * @param enabled tắt chỉ được ở profile {@code dev} (kiểm ở {@code SecurityConfiguration}); tắt thì mọi quyền coi như đã qua MFA
     * @param acr     giá trị {@code acr} của token đã qua MFA, và là giá trị lõi đòi ở {@code acr_values} của lỗi step-up
     * @param maxAge  tuổi tối đa của {@code auth_time} (lần đăng nhập gốc; refresh token không làm mới nó)
     */
    record Mfa(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("mep-mfa") String acr,
            @DefaultValue("15m") Duration maxAge) {

        static final Mfa DEFAULT = new Mfa(true, "mep-mfa", Duration.ofMinutes(15));

        Mfa {
            // acr đi nguyên vào WWW-Authenticate (RFC 6750): chỉ ký tự in được của ASCII, không dấu cách, dấu nháy,
            // gạch chéo ngược.
            if (acr == null
                    || acr.isBlank()
                    || !acr.strip().chars().allMatch(c -> c > 0x20 && c < 0x7f && c != '"' && c != '\\')) {
                throw new IllegalArgumentException(
                        "mep.security.mfa.acr phải là chuỗi ASCII không rỗng, không có dấu cách và dấu nháy");
            }
            acr = acr.strip();
            if (maxAge == null || maxAge.toSeconds() < 1) {
                throw new IllegalArgumentException(
                        "mep.security.mfa.max-age phải từ 1 giây trở lên (nhận được: " + maxAge + ")");
            }
        }
    }

    @ConstructorBinding
    MepSecurityProperties {
        mfa = mfa == null ? Mfa.DEFAULT : mfa;
        jwkSetUri = jwkSetUri == null || jwkSetUri.isBlank() ? null : jwkSetUri.strip();
        userClients = userClients == null ? List.of() : userClients;
        // Kiểm null tường minh: giá trị đến từ cấu hình ngoài, thiếu khóa thì phải báo đúng tên khóa.
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException(
                    "mep.security.audience phải được khai báo (nhận được: " + audience + ")");
        }
        if (permissionCacheTtl == null || permissionCacheTtl.isNegative() || permissionCacheTtl.isZero()) {
            throw new IllegalArgumentException(
                    "mep.security.permission-cache-ttl phải được khai báo và lớn hơn 0 (nhận được: "
                            + permissionCacheTtl + ")");
        }
        if (userClients.stream().noneMatch(client -> client != null && !client.isBlank())) {
            throw new IllegalArgumentException(
                    "mep.security.user-clients phải khai báo ít nhất một client được cấp token người dùng (mặc định mep-web)");
        }
        userClients = List.copyOf(userClients.stream()
                .map(String::strip)
                .filter(client -> !client.isEmpty())
                .toList());
        if (jwkSetUri != null && !isAbsoluteHttpUrl(jwkSetUri)) {
            throw new IllegalArgumentException(
                    "mep.security.jwk-set-uri phải là URL http hoặc https đầy đủ (giá trị không được ghi lại vì có thể mang thông tin đăng nhập)");
        }
    }

    private static boolean isAbsoluteHttpUrl(String value) {
        try {
            URI uri = new URI(value);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && uri.getHost() != null;
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
