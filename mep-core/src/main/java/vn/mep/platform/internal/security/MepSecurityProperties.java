package vn.mep.platform.internal.security;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cấu hình bảo mật của lõi (khóa {@code mep.security.*} trong {@code application.yml}).
 *
 * @param audience           audience bắt buộc có trong token ({@code aud}); token cấp cho client khác không gọi được lõi
 * @param corsAllowedOrigins origin của giao diện được gọi {@code /api/**} từ trình duyệt
 * @param permissionCacheTtl thời gian giữ quyền đã nạp của một người dùng trước khi nạp lại
 * @param staticGrants       quyền cấu hình sẵn theo {@code sub} của người dùng, cho dev/test (profile {@code dev}); môi
 *                           trường thật nạp từ bảng {@code plt} ở GĐ 0
 * @param serviceClients     client dịch vụ được nhận khi token không có tenant: {@code azp} → các quyền của client đó
 */
@ConfigurationProperties("mep.security")
record MepSecurityProperties(
        String audience,
        @DefaultValue List<String> corsAllowedOrigins,
        Duration permissionCacheTtl,
        @DefaultValue Map<UUID, List<String>> staticGrants,
        @DefaultValue Map<String, List<String>> serviceClients) {

    MepSecurityProperties {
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
    }
}
