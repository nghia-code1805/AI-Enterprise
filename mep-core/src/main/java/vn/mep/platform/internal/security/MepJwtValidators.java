package vn.mep.platform.internal.security;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(MepJwtValidators.class);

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
     * Mô tả lỗi viết tiếng Anh, ngắn, chỉ gồm ASCII: đây là ngoại lệ có chủ ý của quy ước "thông điệp lỗi bằng tiếng
     * Việt", vì nó đi nguyên vào tham số error_description của header WWW-Authenticate. RFC 6750 (mục 3) chỉ cho phép ký
     * tự %x20-21 / %x23-5B / %x5D-7E ở đó (không dấu nháy kép, không gạch chéo ngược), Tomcat thay ký tự ngoài Latin-1
     * bằng dấu cách, và Spring Security âm thầm đổi mô tả vi phạm thành "Invalid token". Không đưa nội dung token vào
     * đây. Lý do bằng tiếng Việt ghi ở log; phản hồi lỗi tiếng Việt đầy đủ (ProblemDetail) làm ở M4.
     */
    private static OAuth2TokenValidator<Jwt> audienceValidator(String audience) {
        OAuth2TokenValidatorResult failure = OAuth2TokenValidatorResult.failure(
                new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "Token audience is not accepted", null));
        return jwt -> {
            List<String> audiences = jwt.getAudience();
            if (audiences != null && audiences.contains(audience)) {
                return OAuth2TokenValidatorResult.success();
            }
            log.debug("Từ chối token: audience không chứa {}", audience);
            return failure;
        };
    }
}
