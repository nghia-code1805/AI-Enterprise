package vn.mep.platform.internal.security;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;

/**
 * Bộ kiểm claim của JWT (chữ ký do {@code NimbusJwtDecoder} kiểm trước đó): token phải do đúng issuer cấp, dành cho
 * lõi (audience), và còn hạn theo {@link Clock} của lõi. Thiếu một trong ba là token bị từ chối (401).
 */
final class MepJwtValidators {

    /** Lệch đồng hồ cho phép giữa Keycloak và lõi khi so {@code exp}/{@code nbf}. */
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

    private MepJwtValidators() {}

    /**
     * @param issuer   {@code iss} bắt buộc (issuer của realm Keycloak)
     * @param audience {@code aud} phải chứa giá trị này
     * @param clock    đồng hồ của lõi dùng để xét hết hạn; test cố định được thời điểm
     */
    static OAuth2TokenValidator<Jwt> of(String issuer, String audience, Clock clock) {
        JwtTimestampValidator timestamp = new JwtTimestampValidator(CLOCK_SKEW);
        timestamp.setClock(clock);
        return new DelegatingOAuth2TokenValidator<>(
                List.of(timestamp, new JwtIssuerValidator(issuer), audienceValidator(audience)));
    }

    /**
     * Mô tả lỗi không chép lại nội dung token vì nó đi vào header {@code WWW-Authenticate} của phản hồi 401. Header
     * HTTP là ISO-8859-1 nên Tomcat thay ký tự tiếng Việt ngoài Latin-1 bằng dấu cách; client chỉ cần mã
     * {@code invalid_token}.
     */
    private static OAuth2TokenValidator<Jwt> audienceValidator(String audience) {
        OAuth2TokenValidatorResult failure = OAuth2TokenValidatorResult.failure(new OAuth2Error(
                OAuth2ErrorCodes.INVALID_TOKEN, "Token không dành cho dịch vụ này (sai audience)", null));
        return jwt -> {
            List<String> audiences = jwt.getAudience();
            return audiences != null && audiences.contains(audience) ? OAuth2TokenValidatorResult.success() : failure;
        };
    }
}
