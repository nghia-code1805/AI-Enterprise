package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.Jwt;

/** Nơi duy nhất đọc tenant từ token (ADR 0024): có claim, sai dạng, thiếu. */
class TenantResolverTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");

    private final TenantResolver resolver = new TenantResolver();

    private static Jwt jwtWith(String claim, Object value) {
        return Jwt.withTokenValue("t")
                .header("alg", "none")
                .claim("sub", "x")
                .claim(claim, value)
                .issuedAt(Instant.parse("2026-12-09T00:00:00Z"))
                .expiresAt(Instant.parse("2026-12-09T00:05:00Z"))
                .build();
    }

    @Test
    void resolvesTenantFromClaim() {
        Jwt jwt = jwtWith("tenant_id", TENANT.toString());

        assertThat(resolver.hasTenant(jwt)).isTrue();
        assertThat(resolver.resolve(jwt)).isEqualTo(TENANT);
    }

    @Test
    void tokenWithoutTenantClaimHasNoTenant() {
        Jwt jwt = jwtWith("azp", "mep-integration");

        assertThat(resolver.hasTenant(jwt)).isFalse();
        assertThat(resolver.resolve(jwt)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "not-a-uuid", "1-1-1-1-1", "0193a000-0000-7000-8000-00000000000a "})
    void malformedClaimHasTenantButDoesNotResolve(String value) {
        Jwt jwt = jwtWith("tenant_id", value);

        assertThat(resolver.hasTenant(jwt)).isTrue();
        assertThat(resolver.resolve(jwt)).isNull();
    }

    @Test
    void nonStringClaimDoesNotResolve() {
        Jwt jwt = jwtWith("tenant_id", 42);

        assertThat(resolver.hasTenant(jwt)).isTrue();
        assertThat(resolver.resolve(jwt)).isNull();
    }
}
