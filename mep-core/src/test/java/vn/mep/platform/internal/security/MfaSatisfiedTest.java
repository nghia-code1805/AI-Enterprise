package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.testsupport.MutableClock;

/**
 * Cờ {@code mfaSatisfied} do converter tính ở mỗi request từ {@code acr} và {@code auth_time} (ADR 0023, mục 3): đúng mức,
 * đúng biên {@code max-age}, thiếu hoặc sai {@code auth_time}, và token làm mới (giữ {@code auth_time} cũ) hết hạn khi đồng hồ chạy.
 */
class MfaSatisfiedTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    private static final Instant NOW = Instant.parse("2026-12-11T03:00:00Z");

    private final MutableClock clock = new MutableClock(NOW, ZoneOffset.UTC);

    private MepJwtAuthenticationConverter converter(boolean enabled) {
        return new MepJwtAuthenticationConverter(
                (tenant, user) -> Set.of(new PermissionGrant("platform.role:create", null)),
                new MepSecurityProperties(
                        "mep-core",
                        List.of(),
                        Duration.ofSeconds(60),
                        Map.of(),
                        Map.of(),
                        List.of("mep-web"),
                        null,
                        new MepSecurityProperties.Mfa(enabled, "mep-mfa", Duration.ofMinutes(15))),
                clock);
    }

    private static Jwt.Builder token() {
        return Jwt.withTokenValue("t")
                .header("alg", "RS256")
                .subject(USER.toString())
                .claim("tenant_id", TENANT.toString())
                .claim("azp", "mep-web")
                .issuedAt(NOW.minusSeconds(60))
                .expiresAt(NOW.plusSeconds(240));
    }

    private boolean satisfied(Jwt jwt) {
        return converter(true).convert(jwt).mfaSatisfied();
    }

    @Test
    void acrMissingLowOrWrongIsNotSatisfied() {
        long authTime = NOW.getEpochSecond();
        assertThat(satisfied(token().claim("auth_time", authTime).build())).isFalse();
        assertThat(satisfied(
                        token().claim("acr", "0").claim("auth_time", authTime).build()))
                .isFalse();
        assertThat(satisfied(
                        token().claim("acr", "1").claim("auth_time", authTime).build()))
                .isFalse();
        assertThat(satisfied(
                        token().claim("acr", 2).claim("auth_time", authTime).build()))
                .isFalse();
    }

    @Test
    void correctAcrWithFreshAuthTimeIsSatisfied() {
        assertThat(satisfied(token().claim("acr", "mep-mfa")
                        .claim("auth_time", NOW.getEpochSecond())
                        .build()))
                .isTrue();
    }

    @Test
    void maxAgeBoundaryIsInclusive() {
        long exactly = NOW.minus(Duration.ofMinutes(15)).getEpochSecond();
        assertThat(satisfied(token().claim("acr", "mep-mfa")
                        .claim("auth_time", exactly)
                        .build()))
                .isTrue();
        assertThat(satisfied(token().claim("acr", "mep-mfa")
                        .claim("auth_time", exactly - 1)
                        .build()))
                .isFalse();
    }

    @Test
    void missingOrMalformedOrFutureAuthTimeIsNotSatisfied() {
        assertThat(satisfied(token().claim("acr", "mep-mfa").build())).isFalse();
        assertThat(satisfied(token().claim("acr", "mep-mfa")
                        .claim("auth_time", "now")
                        .build()))
                .isFalse();
        assertThat(satisfied(token().claim("acr", "mep-mfa")
                        .claim("auth_time", NOW.plusSeconds(3600).getEpochSecond())
                        .build()))
                .isFalse();
        // Lệch đồng hồ nhỏ (bằng độ lệch cho phép của bộ kiểm hạn) vẫn chấp nhận.
        assertThat(satisfied(token().claim("acr", "mep-mfa")
                        .claim("auth_time", NOW.plusSeconds(10).getEpochSecond())
                        .build()))
                .isTrue();
    }

    /** Làm mới token giữ nguyên acr và auth_time của lần đăng nhập gốc: đồng hồ chạy thì cùng token hết thỏa. */
    @Test
    void refreshedTokenKeepsOldAuthTimeSoItExpiresAsTheClockAdvances() {
        Jwt refreshed = token().claim("acr", "mep-mfa")
                .claim("auth_time", NOW.minus(Duration.ofMinutes(10)).getEpochSecond())
                .build();
        assertThat(satisfied(refreshed)).isTrue();
        clock.advance(Duration.ofMinutes(5));
        assertThat(satisfied(refreshed)).isTrue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(satisfied(refreshed)).isFalse();
    }

    /** Thời điểm hết hiệu lực báo cho giao diện là giờ đăng nhập gốc cộng thời hạn; chưa thỏa thì không có. */
    @Test
    void validUntilIsTheOriginalLoginPlusMaxAge() {
        Instant login = NOW.minus(Duration.ofMinutes(10));
        Jwt fresh = token().claim("acr", "mep-mfa")
                .claim("auth_time", login.getEpochSecond())
                .build();
        assertThat(converter(true).convert(fresh).mfaValidUntil()).isEqualTo(login.plus(Duration.ofMinutes(15)));
        assertThat(converter(true).convert(token().build()).mfaValidUntil()).isNull();
        assertThat(converter(false).convert(fresh).mfaValidUntil()).isNull();
    }

    @Test
    void disabledMfaCountsAsSatisfiedForDevOnly() {
        assertThat(converter(false).convert(token().build()).mfaSatisfied()).isTrue();
    }

    @Test
    void serviceClientNeverCountsAsSatisfied() {
        MepAuthenticationToken service = new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of()));
        assertThat(service.mfaSatisfied()).isFalse();
    }

    @Test
    void startupGuardRefusesDisabledMfaOutsideDev() {
        org.assertj.core.api.Assertions.assertThatIllegalStateException()
                .isThrownBy(() -> new MfaStartupGuard(false, false))
                .withMessageContaining("profile dev");
        new MfaStartupGuard(false, true);
        new MfaStartupGuard(true, false);
    }

    @Test
    void acrAndMaxAgeAreValidated() {
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new MepSecurityProperties.Mfa(true, "mep mfa", Duration.ofMinutes(1)));
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new MepSecurityProperties.Mfa(true, "mep-mfa", Duration.ZERO));
    }
}
