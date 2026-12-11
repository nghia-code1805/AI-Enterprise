package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.security.Rfc6750Syntax;

/**
 * Bộ chuyển {@code Jwt → MepAuthenticationToken}: tenant và người dùng chỉ đến từ claim {@code tenant_id} và
 * {@code sub}; claim hỏng là 401 ({@link InvalidBearerTokenException}), không phải 500 và không chạy thiếu tenant.
 */
class MepJwtAuthenticationConverterTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    private static final UUID ORG_UNIT = UUID.fromString("0193a000-0000-7000-8000-0000000000c1");

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T03:00:00Z"), ZoneOffset.UTC);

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
                    Map.of("mep-integration", List.of("integration.callback:write")),
                    List.of("mep-web", "mep-dev-cli"),
                    null),
            CLOCK);

    /** Cấu hình production: chỉ {@code mep-web} được cấp token người dùng. */
    private final MepJwtAuthenticationConverter productionConverter = new MepJwtAuthenticationConverter(
            resolver,
            new MepSecurityProperties(
                    "mep-core",
                    List.of(),
                    Duration.ofSeconds(60),
                    Map.of(),
                    Map.of("mep-integration", List.of("integration.callback:write")),
                    List.of("mep-web"),
                    null),
            CLOCK);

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
                .claim("azp", "mep-dev-cli")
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

    @Test
    void userTokenFromClientOutsideAllowlistIsRejected() {
        Jwt jwt = userToken().build(); // azp = mep-dev-cli, cấu hình production chỉ cho mep-web

        assertThatExceptionOfType(InvalidBearerTokenException.class)
                .isThrownBy(() -> productionConverter.convert(jwt))
                .satisfies(e -> assertThat(e.getError().getErrorCode()).isEqualTo("invalid_token"));
        assertThat(resolverCalls).hasValue(0);
    }

    @Test
    void userTokenFromAllowedClientPasses() {
        Jwt jwt = userToken().claim("azp", "mep-web").build();

        MepAuthenticationToken authentication = productionConverter.convert(jwt);

        assertThat(authentication.getPrincipal()).isInstanceOf(CurrentUser.class);
        assertThat(resolverCalls).hasValue(1);
    }

    @Test
    void userTokenWithoutAuthorizedPartyIsRejectedBecauseAllowlistIsNeverEmpty() {
        Jwt jwt = Jwt.withTokenValue("token-gia")
                .header("alg", "RS256")
                .subject(USER.toString())
                .claim("tenant_id", TENANT.toString())
                .claim("preferred_username", "sales.a")
                .build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> converter.convert(jwt));
        assertThat(resolverCalls).hasValue(0);
    }

    @Test
    void userTokenWithNonStringAuthorizedPartyIsRejected() {
        Jwt jwt = userToken().claim("azp", List.of("mep-web")).build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> converter.convert(jwt));
    }

    @Test
    void allowlistMatchesExactlyNotByPrefixOrCase() {
        for (String azp : List.of("mep-web-evil", "MEP-WEB", "mep-web ", "mep")) {
            Jwt jwt = userToken().claim("azp", azp).build();

            assertThatExceptionOfType(InvalidBearerTokenException.class)
                    .as(azp)
                    .isThrownBy(() -> productionConverter.convert(jwt));
        }
    }

    @Test
    void serviceTokenIsNotSubjectToTheUserClientAllowlist() {
        // mep-integration không có trong user-clients nhưng token không có tenant_id nên đi đường client dịch vụ.
        MepAuthenticationToken authentication =
                productionConverter.convert(serviceToken("mep-integration").build());

        assertThat(authentication.getPrincipal()).isInstanceOf(ServiceClient.class);
    }

    @Test
    void integrationClientTokenCarryingATenantIsAUserTokenAndRejected() {
        // Client dịch vụ không được mạo danh người dùng của một tenant: có tenant_id thì chịu allowlist người dùng.
        Jwt jwt = serviceToken("mep-integration")
                .claim("tenant_id", TENANT.toString())
                .build();

        assertThatExceptionOfType(InvalidBearerTokenException.class).isThrownBy(() -> productionConverter.convert(jwt));
    }

    @Test
    void clientRejectionDoesNotRepeatTheAuthorizedPartyInDescription() {
        Jwt jwt = userToken().claim("azp", "gia-tri-bi-mat-3").build();

        assertThatExceptionOfType(InvalidBearerTokenException.class)
                .isThrownBy(() -> productionConverter.convert(jwt))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("gia-tri-bi-mat-3"))
                .satisfies(e -> assertThat(e.getError().getDescription())
                        .matches(Rfc6750Syntax.ERROR_DESCRIPTION)
                        .contains("client"));
    }

    /**
     * Mô tả lỗi đi vào {@code error_description} của header {@code WWW-Authenticate} (RFC 6750, mục 3): chỉ ASCII in
     * được trừ dấu nháy kép và gạch chéo ngược. Spring Security không báo lỗi khi mô tả vi phạm mà âm thầm thay bằng
     * "Invalid token", nên test ghim cả lý do ({@code reason}): mô tả vẫn là lý do thật, không phải câu thay
     * thế. Lý do tiếng Việt nằm ở log, không nằm ở đây.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedTokens")
    void everyRejectionIsInvalidTokenWithHeaderSafeDescription(String name, Jwt jwt, String reason) {
        InvalidBearerTokenException rejection =
                catchThrowableOfType(InvalidBearerTokenException.class, () -> converter.convert(jwt));

        assertThat(rejection).isNotNull();
        assertThat(rejection.getError().getErrorCode()).isEqualTo("invalid_token");
        assertThat(rejection.getError().getDescription())
                .matches(Rfc6750Syntax.ERROR_DESCRIPTION)
                .contains(reason);
    }

    static Stream<Arguments> rejectedTokens() {
        Jwt withoutSubject = Jwt.withTokenValue("token-gia")
                .header("alg", "RS256")
                .claim("tenant_id", TENANT.toString())
                .build();
        Jwt withoutTenantAndClient = Jwt.withTokenValue("token-gia")
                .header("alg", "RS256")
                .subject(USER.toString())
                .build();
        return Stream.of(
                Arguments.of(
                        "tenant_id is empty", userToken().claim("tenant_id", "").build(), "tenant_id"),
                Arguments.of(
                        "tenant_id is blank",
                        userToken().claim("tenant_id", "  ").build(),
                        "tenant_id"),
                Arguments.of(
                        "tenant_id is not a UUID",
                        userToken().claim("tenant_id", "khong-phai-uuid").build(),
                        "tenant_id"),
                Arguments.of(
                        "tenant_id is not a string",
                        userToken()
                                .claim("tenant_id", List.of(TENANT.toString()))
                                .build(),
                        "tenant_id"),
                Arguments.of(
                        "sub is not a UUID",
                        userToken().subject("khong-phai-uuid").build(),
                        "sub claim"),
                Arguments.of(
                        "sub is the system user",
                        userToken()
                                .subject("00000000-0000-0000-0000-000000000000")
                                .build(),
                        "sub claim"),
                Arguments.of("sub is missing", withoutSubject, "sub claim"),
                Arguments.of(
                        "no tenant_id and unknown client",
                        serviceToken("admin-cli").build(),
                        "service client"),
                Arguments.of("no tenant_id and no authorized party", withoutTenantAndClient, "service client"));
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
