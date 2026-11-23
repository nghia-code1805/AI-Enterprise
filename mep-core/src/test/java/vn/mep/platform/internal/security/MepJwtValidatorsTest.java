package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Bộ kiểm JWT của lõi: issuer đúng, audience {@code mep-core}, thời hạn theo {@code Clock} với lệch đồng hồ 30 giây.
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
