package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jwt.JWTClaimsSet;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import vn.mep.testsupport.security.LocalJwtIssuer;

/**
 * {@code mep.security.jwk-set-uri} chỉ đổi nơi lấy khóa kiểm chữ ký, không đổi việc kiểm {@code iss}: {@code iss} luôn phải
 * bằng {@code issuer-uri}. Phép thử dùng máy chủ JWKS thật của {@link LocalJwtIssuer} (HTTP loopback, không cần Docker) nhưng
 * khai {@code issuer-uri} là một địa chỉ khác (kiểu "compose gọi Keycloak bằng tên mạng nội bộ, token vẫn mang issuer công
 * khai"): khóa chỉ lấy được khi decoder dùng {@code jwk-set-uri}, còn {@code iss} khớp {@code issuer-uri} chứ không khớp nơi
 * đặt khóa.
 */
class JwtDecoderJwkSetUriTest {

    private static final String PUBLIC_ISSUER = "https://sso.mep.example/realms/mep";
    private static final String JWK_SET_URI = LocalJwtIssuer.issuer() + "/protocol/openid-connect/certs";
    private static final Instant NOW = Instant.parse("2026-11-30T03:00:00Z");
    private static final String USER = "0193a000-0000-7000-8000-0000000000a1";
    private static final String TENANT = "0193a000-0000-7000-8000-00000000000a";

    private final SecurityConfiguration configuration = new SecurityConfiguration();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void usesJwkSetUriWhenDeclaredAndStillRequiresIssuerOfIssuerUri() {
        JwtDecoder decoder = configuration.jwtDecoder(PUBLIC_ISSUER, properties(JWK_SET_URI), clock);

        Jwt jwt = decoder.decode(sign(claims().issuer(PUBLIC_ISSUER)));

        assertThat(jwt.getSubject()).isEqualTo(USER);
    }

    @Test
    void rejectsTokenWhoseIssuerIsTheJwksHostInsteadOfIssuerUri() {
        JwtDecoder decoder = configuration.jwtDecoder(PUBLIC_ISSUER, properties(JWK_SET_URI), clock);
        String token = sign(claims().issuer(LocalJwtIssuer.issuer()));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    @Test
    void rejectsWrongAudienceEvenWithJwkSetUri() {
        JwtDecoder decoder = configuration.jwtDecoder(PUBLIC_ISSUER, properties(JWK_SET_URI), clock);
        String token = sign(claims().issuer(PUBLIC_ISSUER).audience(List.of("account")));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    @Test
    void withoutJwkSetUriKeysComeFromIssuerUriAndTheKeyServerIsNotAskedElsewhere() {
        // PUBLIC_ISSUER không phục vụ JWKS: không khai jwk-set-uri thì khóa phải lấy ở đó và việc giải mã thất bại.
        // Thất bại là JwtException (không lấy được khóa), không phải lọt token chưa kiểm chữ ký.
        JwtDecoder decoder = configuration.jwtDecoder("http://127.0.0.1:1/realms/mep", properties(null), clock);
        String token = sign(claims().issuer("http://127.0.0.1:1/realms/mep"));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void derivedJwksUrlIsIssuerPlusCertsPath() {
        assertThat(SecurityConfiguration.jwkSetUri("http://localhost:8280/realms/mep", properties(null)))
                .isEqualTo("http://localhost:8280/realms/mep/protocol/openid-connect/certs");
        assertThat(SecurityConfiguration.jwkSetUri("http://localhost:8280/realms/mep", properties(JWK_SET_URI)))
                .isEqualTo(JWK_SET_URI);
    }

    private static JWTClaimsSet.Builder claims() {
        return LocalJwtIssuer.validClaims(NOW, USER, TENANT);
    }

    private static String sign(JWTClaimsSet.Builder claims) {
        return LocalJwtIssuer.sign(claims.build());
    }

    private static MepSecurityProperties properties(String jwkSetUri) {
        return new MepSecurityProperties(
                "mep-core", List.of(), Duration.ofSeconds(60), Map.of(), Map.of(), List.of("mep-web"), jwkSetUri);
    }
}
