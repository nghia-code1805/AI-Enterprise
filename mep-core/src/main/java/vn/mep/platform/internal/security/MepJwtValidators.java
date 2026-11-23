package vn.mep.platform.internal.security;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;

/**
 * Bộ kiểm claim của JWT (chữ ký do {@code NimbusJwtDecoder} kiểm trước đó). Token phải do đúng issuer cấp, dành cho
 * lõi (audience), có {@code exp} và còn hạn theo {@link Clock} của lõi, có header {@code typ} là {@code JWT} (hoặc
 * không có header đó), và không ràng buộc khóa người gửi (claim {@code cnf}). Vi phạm một điều là token bị từ chối
 * (401).
 * <p>
 * Bộ này dựng bằng {@link JwtValidators#createDefaultWithValidators(List)} chứ không phải {@code new
 * DelegatingOAuth2TokenValidator}: ở Spring Security 7.x, builder của {@code NimbusJwtDecoder} tắt phần kiểm {@code
 * typ} của Nimbus và dựa vào {@code JwtTypeValidator} trong bộ mặc định, còn {@code X509CertificateThumbprintValidator}
 * kiểm token gắn chứng chỉ. {@code decoder.setJwtValidator(...)} thay trọn bộ, nên một bộ tự dựng sẽ làm mất các bộ
 * kiểm mặc định đó (kể cả bộ mặc định mới ở bản Spring Security sau này). Bộ thời gian của lõi
 * ({@code JwtTimestampValidator} với {@link Clock} và lệch đồng hồ riêng) được giữ làm bộ thời gian duy nhất.
 * <p>
 * Mô tả lỗi theo quy ước ASCII của gói, xem Javadoc của gói {@code vn.mep.platform.internal.security}.
 */
final class MepJwtValidators {

    private static final Logger log = LoggerFactory.getLogger(MepJwtValidators.class);

    /** Lệch đồng hồ cho phép giữa Keycloak và lõi khi so {@code exp}/{@code nbf}. */
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

    private static final String AUDIENCE_REJECTED = "Token audience is not accepted";
    private static final String KEY_BOUND_REJECTED = "Token bound to a key or certificate is not accepted";

    private MepJwtValidators() {}

    /**
     * @param issuer   {@code iss} bắt buộc (issuer của realm Keycloak)
     * @param audience {@code aud} phải chứa giá trị này
     * @param clock    đồng hồ của lõi dùng để xét hết hạn; test cố định được thời điểm
     */
    static OAuth2TokenValidator<Jwt> of(String issuer, String audience, Clock clock) {
        JwtTimestampValidator timestamp = new JwtTimestampValidator(CLOCK_SKEW);
        timestamp.setClock(clock);
        // Mặc định bộ này cho qua token không có exp (token không bao giờ hết hạn); Keycloak luôn cấp exp.
        timestamp.setAllowEmptyExpiryClaim(false);
        return JwtValidators.createDefaultWithValidators(List.of(
                timestamp, new JwtIssuerValidator(issuer), audienceValidator(audience), rejectConfirmationClaim()));
    }

    private static OAuth2TokenValidator<Jwt> audienceValidator(String audience) {
        OAuth2TokenValidatorResult failure = invalidToken(AUDIENCE_REJECTED);
        return jwt -> {
            List<String> audiences = jwt.getAudience();
            if (audiences != null && audiences.contains(audience)) {
                return OAuth2TokenValidatorResult.success();
            }
            log.debug("Từ chối token: audience không chứa {}", audience);
            return failure;
        };
    }

    /**
     * Từ chối mọi token có claim {@code cnf} (token ràng buộc người gửi: {@code jkt} của DPoP theo RFC 9449,
     * {@code x5t#S256} của TLS tương hỗ theo RFC 8705). Lõi không kiểm khóa người gửi, nên nhận token đó như Bearer là
     * bỏ mất ràng buộc: ai lấy được token cũng dùng được. {@code BearerTokenAuthenticationFilter} chỉ nhận ra token
     * DPoP khi principal là {@code AbstractOAuth2TokenAuthenticationToken}, còn {@link MepAuthenticationToken} thì
     * không, nên không thể trông vào filter đó.
     */
    private static OAuth2TokenValidator<Jwt> rejectConfirmationClaim() {
        OAuth2TokenValidatorResult failure = invalidToken(KEY_BOUND_REJECTED);
        return jwt -> {
            if (jwt.hasClaim("cnf")) {
                log.debug("Từ chối token: có claim cnf (token ràng buộc khóa người gửi, lõi không hỗ trợ)");
                return failure;
            }
            return OAuth2TokenValidatorResult.success();
        };
    }

    private static OAuth2TokenValidatorResult invalidToken(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
