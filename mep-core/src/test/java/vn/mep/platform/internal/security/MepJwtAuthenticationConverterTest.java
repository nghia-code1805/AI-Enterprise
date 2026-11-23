package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;

/**
 * Bộ chuyển {@code Jwt → MepAuthenticationToken}: tenant và người dùng chỉ đến từ claim {@code tenant_id} và
 * {@code sub}; claim hỏng là 401 ({@link InvalidBearerTokenException}), không phải 500 và không chạy thiếu tenant.
 */
class MepJwtAuthenticationConverterTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    private static final UUID ORG_UNIT = UUID.fromString("0193a000-0000-7000-8000-0000000000c1");

    /** Resolver giả ghi lại tenant/người dùng mà nó thấy trong {@link TenantContext} mỗi lần được gọi. */
    private final List<Optional<UUID>> tenantsSeenByResolver = new ArrayList<>();

    private final List<Optional<UUID>> usersSeenByResolver = new ArrayList<>();
    private final AtomicInteger resolverCalls = new AtomicInteger();

    private final PermissionResolver resolver = (tenantId, userId) -> {
        resolverCalls.incrementAndGet();
        tenantsSeenByResolver.add(TenantContext.currentTenantId());
        usersSeenByResolver.add(TenantContext.currentUserId());
        return Set.of(
                new PermissionGrant("sales.order:read", null), new PermissionGrant("sales.order:approve", ORG_UNIT));
    };

    private final MepJwtAuthenticationConverter converter = new MepJwtAuthenticationConverter(
            resolver,
            new MepSecurityProperties(
                    "mep-core",
                    List.of(),
                    Duration.ofSeconds(60),
                    Map.of(),
                    Map.of("mep-integration", List.of("integration.callback:write"))));

    @Test
    void userTokenBecomesCurrentUserWithResolvedGrants() {
        Jwt jwt = userToken().claim("name", "Nguyễn Văn An").build();

        MepAuthenticationToken authentication = converter.convert(jwt);

        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getPrincipal()).isInstanceOf(CurrentUser.class);
        CurrentUser user = (CurrentUser) authentication.getPrincipal();
        assertThat(user.userId()).isEqualTo(USER);
        assertThat(user.tenantId()).isEqualTo(TENANT);
        assertThat(user.username()).isEqualTo("sales.a");
        assertThat(user.displayName()).isEqualTo("Nguyễn Văn An");
        assertThat(user.grants())
                .containsExactlyInAnyOrder(
                        new PermissionGrant("sales.order:read", null),
                        new PermissionGrant("sales.order:approve", ORG_UNIT));
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("sales.order:read", "sales.order:approve");
    }

    @Test
    void displayNameFallsBackToUsername() {
        CurrentUser user = (CurrentUser) converter.convert(userToken().build()).getPrincipal();

        assertThat(user.displayName()).isEqualTo("sales.a");
    }

    @Test
    void usernameFallsBackToSubjectWhenTokenHasNone() {
        Jwt jwt = Jwt.withTokenValue("token-gia")
                .header("alg", "RS256")
                .subject(USER.toString())
                .claim("tenant_id", TENANT.toString())
                .build();

        CurrentUser user = (CurrentUser) converter.convert(jwt).getPrincipal();

        assertThat(user.username()).isEqualTo(USER.toString());
        assertThat(user.displayName()).isEqualTo(USER.toString());
    }

    @Test
    void resolverRunsInsideTokenTenantScopeAndScopeEndsAfterwards() {
        converter.convert(userToken().build());

        assertThat(tenantsSeenByResolver).containsExactly(Optional.of(TENANT));
        assertThat(usersSeenByResolver).containsExactly(Optional.of(USER));
        assertThat(TenantContext.currentTenantId()).isEmpty();
        assertThat(TenantContext.currentUserId()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "khong-phai-uuid", "1-1-1-1-1", "0193a000-0000-7000-8000-00000000000a-x"})
    void rejectsTenantClaimThatIsBlankOrNotAUuid(String tenantClaim) {
        Jwt jwt = userToken().claim("tenant_id", tenantClaim).build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> converter.convert(jwt));
        assertThat(resolverCalls).hasValue(0);
    }

    @Test
    void rejectsTenantClaimThatIsNotAString() {
        Jwt jwt = userToken().claim("tenant_id", List.of(TENANT.toString())).build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> converter.convert(jwt));
    }

    @Test
    void blankTenantClaimIsNotTreatedAsMissingForServiceClient() {
        Jwt jwt = serviceToken("mep-integration").claim("tenant_id", "").build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> converter.convert(jwt));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "khong-phai-uuid", "1-1-1-1-1", "00000000-0000-0000-0000-000000000000"})
    void rejectsSubjectThatIsNotARealUserId(String subject) {
        Jwt jwt = userToken().subject(subject).build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> converter.convert(jwt));
        assertThat(resolverCalls).hasValue(0);
    }

    @Test
    void rejectsTokenWithoutSubject() {
        Jwt jwt = Jwt.withTokenValue("token-gia")
                .header("alg", "RS256")
                .claim("tenant_id", TENANT.toString())
                .claim("preferred_username", "sales.a")
                .build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> converter.convert(jwt));
    }

    @Test
    void rejectionMessagesDoNotRepeatClaimValues() {
        Jwt badTenant = userToken().claim("tenant_id", "gia-tri-bi-mat-1").build();
        Jwt badSubject = userToken().subject("gia-tri-bi-mat-2").build();

        assertThatExceptionOfType(InvalidBearerTokenException.class)
                .isThrownBy(() -> converter.convert(badTenant))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("gia-tri-bi-mat-1"));
        assertThatExceptionOfType(InvalidBearerTokenException.class)
                .isThrownBy(() -> converter.convert(badSubject))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("gia-tri-bi-mat-2"));
    }

    @Test
    void tokenFromIntegrationClientWithoutTenantBecomesServiceClient() {
        MepAuthenticationToken authentication =
                converter.convert(serviceToken("mep-integration").build());

        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getPrincipal())
                .isEqualTo(new ServiceClient("mep-integration", Set.of("integration.callback:write")));
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("integration.callback:write");
        assertThat(resolverCalls).hasValue(0);
        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    @Test
    void rejectsTokenWithoutTenantFromUnknownClient() {
        Jwt jwt = serviceToken("admin-cli").build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> converter.convert(jwt));
    }

    @Test
    void rejectsTokenWithoutTenantAndWithoutAuthorizedParty() {
        Jwt jwt = Jwt.withTokenValue("token-gia")
                .header("alg", "RS256")
                .subject(USER.toString())
                .issuedAt(Instant.parse("2026-11-23T03:00:00Z"))
                .build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> converter.convert(jwt));
    }

    @Test
    void webClientTokenWithoutTenantIsNotTakenForServiceClient() {
        Jwt jwt = serviceToken("mep-web").build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> converter.convert(jwt));
    }

    private static Jwt.Builder userToken() {
        return Jwt.withTokenValue("token-gia")
                .header("alg", "RS256")
                .subject(USER.toString())
                .claim("tenant_id", TENANT.toString())
                .claim("preferred_username", "sales.a")
                .claim("azp", "mep-dev-cli");
    }

    private static Jwt.Builder serviceToken(String authorizedParty) {
        return Jwt.withTokenValue("token-gia")
                .header("alg", "RS256")
                .subject("0193a000-0000-7000-8000-0000000000e1")
                .claim("azp", authorizedParty);
    }
}
