package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import vn.mep.testsupport.security.Rfc6750Syntax;

/**
 * Bộ kiểm JWT của lõi: issuer đúng, audience {@code mep-core}, bắt buộc có {@code exp} và còn hạn theo {@code Clock}
 * với lệch đồng hồ 30 giây, header {@code typ} là {@code JWT} (hoặc vắng), và không ràng buộc khóa (claim {@code cnf}).
 * Chữ ký do {@code NimbusJwtDecoder} kiểm, không nằm trong bộ này.
 */
class MepJwtValidatorsTest {

    private static final String ISSUER = "http://localhost:8280/realms/mep";
    private static final String AUDIENCE = "mep-core";
    private static final Instant NOW = Instant.parse("2026-11-23T03:00:00Z");

    private final OAuth2TokenValidator<Jwt> validator =
            MepJwtValidators.of(ISSUER, AUDIENCE, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void acceptsTokenWithRightIssuerAudienceAndExpiry() {
        assertThat(validate(token().build())).isTrue();
    }

    @Test
    void acceptsTokenWhoseAudienceListsSeveralServices() {
        Jwt jwt = token().audience(List.of("account", AUDIENCE)).build();

        assertThat(validate(jwt)).isTrue();
    }

    @Test
    void rejectsOtherIssuer() {
        Jwt jwt = token().issuer("http://localhost:8280/realms/khac").build();

        assertThat(validate(jwt)).isFalse();
    }

    @Test
    void rejectsTokenWithoutIssuer() {
        Jwt jwt = tokenWithoutIssuer().build();

        assertThat(validate(jwt)).isFalse();
    }

    @Test
    void rejectsAudienceWithoutCoreService() {
        Jwt jwt = token().audience(List.of("account")).build();

        assertThat(validate(jwt)).isFalse();
    }

    @Test
    void rejectsTokenWithoutAudience() {
        Jwt jwt = tokenWithoutAudience().build();

        assertThat(validate(jwt)).isFalse();
    }

    @Test
    void rejectsTokenExpiredBeyondClockSkew() {
        Jwt jwt = token().expiresAt(NOW.minusSeconds(31)).build();

        assertThat(validate(jwt)).isFalse();
    }

    @Test
    void acceptsTokenExpiredWithinClockSkew() {
        Jwt jwt = token().expiresAt(NOW.minusSeconds(29)).build();

        assertThat(validate(jwt)).isTrue();
    }

    @Test
    void acceptsTokenWhoseTypeHeaderIsJwt() {
        Jwt jwt = token().header("typ", "JWT").build();

        assertThat(validate(jwt)).isTrue();
    }

    @Test
    void acceptsTokenWithoutTypeHeader() {
        Jwt jwt = token().build();

        assertThat(jwt.getHeaders()).doesNotContainKey("typ");
        assertThat(validate(jwt)).isTrue();
    }

    @Test
    void rejectsTokenWhoseTypeHeaderIsNotJwt() {
        Jwt jwt = token().header("typ", "logout+jwt").build();

        assertThat(validate(jwt)).isFalse();
    }

    @Test
    void rejectsTokenBoundToDpopKey() {
        Jwt jwt = token().claim("cnf", Map.of("jkt", "0ZcOCORZNYy-DWpqq30jZyJGHTN0d2HglBV3uiguA4I"))
                .build();

        assertThat(validate(jwt)).isFalse();
    }

    @Test
    void rejectsTokenBoundToClientCertificate() {
        Jwt jwt = token().claim("cnf", Map.of("x5t#S256", "bwcK0esc3ACC3DB2Y5_lESsXE8o9ltc05O89jdN-dg2"))
                .build();

        assertThat(validate(jwt)).isFalse();
    }

    @Test
    void rejectsTokenWithoutExpiry() {
        Jwt jwt = token().claims(claims -> claims.remove(JwtClaimNames.EXP)).build();

        assertThat(jwt.getExpiresAt()).isNull();
        assertThat(validate(jwt)).isFalse();
    }

    @Test
    void rejectsTokenNotYetValidBeyondClockSkew() {
        Jwt jwt = token().notBefore(NOW.plusSeconds(31)).build();

        assertThat(validate(jwt)).isFalse();
    }

    @Test
    void failureDescriptionDoesNotRepeatTokenContents() {
        Jwt jwt = token().audience(List.of("mat-khau-bi-mat")).build();

        OAuth2TokenValidatorResult result = validator.validate(jwt);

        assertThat(result.getErrors())
                .isNotEmpty()
                .allSatisfy(error -> assertThat(error.getDescription()).doesNotContain("mat-khau-bi-mat"));
    }

    /**
     * Mô tả lỗi đi vào {@code error_description} của header {@code WWW-Authenticate} (RFC 6750, mục 3): chỉ ASCII in
     * được trừ dấu nháy kép và gạch chéo ngược, vì Tomcat thay ký tự ngoài Latin-1 bằng dấu cách.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedTokens")
    void everyFailureIsInvalidTokenWithHeaderSafeDescription(String name, Jwt jwt) {
        OAuth2TokenValidatorResult result = validator.validate(jwt);

        assertThat(result.getErrors()).isNotEmpty().allSatisfy(error -> {
            assertThat(error.getErrorCode()).isEqualTo("invalid_token");
            assertThat(error.getDescription()).matches(Rfc6750Syntax.ERROR_DESCRIPTION);
        });
    }

    static Stream<Arguments> rejectedTokens() {
        return Stream.of(
                Arguments.of(
                        "other issuer",
                        token().issuer("http://localhost:8280/realms/khac").build()),
                Arguments.of("no issuer", tokenWithoutIssuer().build()),
                Arguments.of(
                        "audience without core service",
                        token().audience(List.of("account")).build()),
                Arguments.of("no audience", tokenWithoutAudience().build()),
                Arguments.of("expired", token().expiresAt(NOW.minusSeconds(31)).build()),
                Arguments.of(
                        "no expiry",
                        token().claims(claims -> claims.remove(JwtClaimNames.EXP))
                                .build()),
                Arguments.of(
                        "not yet valid", token().notBefore(NOW.plusSeconds(31)).build()),
                Arguments.of(
                        "type header is not JWT",
                        token().header("typ", "logout+jwt").build()),
                Arguments.of(
                        "bound to a DPoP key",
                        token().claim("cnf", Map.of("jkt", "khoa-dpop")).build()),
                Arguments.of(
                        "bound to a client certificate",
                        token().claim("cnf", Map.of("x5t#S256", "dau-van-tay")).build()));
    }

    private boolean validate(Jwt jwt) {
        return !validator.validate(jwt).hasErrors();
    }

    /** Token hợp lệ làm mốc: mỗi test chỉ đổi đúng một thuộc tính. */
    private static Jwt.Builder token() {
        return tokenWithoutAudience().audience(List.of(AUDIENCE));
    }

    private static Jwt.Builder tokenWithoutAudience() {
        return tokenWithoutIssuer().issuer(ISSUER);
    }

    private static Jwt.Builder tokenWithoutIssuer() {
        return Jwt.withTokenValue("token-gia")
                .header("alg", "RS256")
                .subject("0193a000-0000-7000-8000-0000000000a1")
                .issuedAt(NOW.minusSeconds(60))
                .expiresAt(NOW.plusSeconds(240));
    }
}
