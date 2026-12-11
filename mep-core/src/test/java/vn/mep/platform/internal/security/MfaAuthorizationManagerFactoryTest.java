package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.UUID;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.authorization.AuthorizationManager;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Bước kiểm quyền có đăng nhập hai lớp (ADR 0023, mục 3 và 4): người dùng, client dịch vụ, worker; {@code hasAuthority}, {@code
 * hasAnyAuthority}, {@code hasAllAuthorities}; người không giữ quyền vẫn 403; tắt MFA thì không đòi.
 */
class MfaAuthorizationManagerFactoryTest {

    private static final String SENSITIVE = "platform.role:create";
    private static final String PLAIN = "platform.role:read";
    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");

    private final MethodInvocation invocation = Mockito.mock(MethodInvocation.class);

    private MfaAuthorizationManagerFactory factory(boolean enabled) {
        MfaPermissionCatalog catalog = Mockito.mock(MfaPermissionCatalog.class);
        Mockito.when(catalog.requiresMfa(Mockito.anyString()))
                .thenAnswer(call -> SENSITIVE.equals(call.getArgument(0)));
        return new MfaAuthorizationManagerFactory(() -> catalog, () -> enabled);
    }

    private static MepAuthenticationToken user(boolean mfa, String... permissions) {
        Set<PermissionGrant> grants = new java.util.HashSet<>();
        for (String permission : permissions) {
            grants.add(new PermissionGrant(permission, null));
        }
        return new MepAuthenticationToken(new CurrentUser(USER, TENANT, "u", "U", grants), mfa);
    }

    private boolean granted(AuthorizationManager<MethodInvocation> manager, MepAuthenticationToken token) {
        return manager.authorize(() -> token, invocation).isGranted();
    }

    @Test
    void sensitivePermissionNeedsMfaForUsers() {
        AuthorizationManager<MethodInvocation> manager = factory(true).hasAuthority(SENSITIVE);

        assertThat(granted(manager, user(true, SENSITIVE))).isTrue();
        assertThatThrownBy(() -> granted(manager, user(false, SENSITIVE))).isInstanceOf(MfaRequiredException.class);
    }

    @Test
    void plainPermissionNeverNeedsMfa() {
        assertThat(granted(factory(true).hasAuthority(PLAIN), user(false, PLAIN)))
                .isTrue();
    }

    @Test
    void userWithoutThePermissionStays403NotStepUp() {
        AuthorizationManager<MethodInvocation> manager = factory(true).hasAuthority(SENSITIVE);

        assertThat(granted(manager, user(false, PLAIN))).isFalse();
    }

    @Test
    void anyAuthorityPassesOnAHeldPermissionThatNeedsNoMfa() {
        AuthorizationManager<MethodInvocation> manager = factory(true).hasAnyAuthority(SENSITIVE, PLAIN);

        assertThat(granted(manager, user(false, SENSITIVE, PLAIN))).isTrue();
        assertThatThrownBy(() -> granted(manager, user(false, SENSITIVE))).isInstanceOf(MfaRequiredException.class);
    }

    @Test
    void allAuthoritiesNeedMfaWhenAnyOfThemDoes() {
        AuthorizationManager<MethodInvocation> manager = factory(true).hasAllAuthorities(SENSITIVE, PLAIN);

        assertThat(granted(manager, user(true, SENSITIVE, PLAIN))).isTrue();
        assertThatThrownBy(() -> granted(manager, user(false, SENSITIVE, PLAIN)))
                .isInstanceOf(MfaRequiredException.class);
    }

    @Test
    void serviceClientsAreDeniedASensitivePermissionButKeepThePlainOnes() {
        MepAuthenticationToken service =
                new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of(SENSITIVE, PLAIN)));

        assertThat(granted(factory(true).hasAuthority(SENSITIVE), service)).isFalse();
        assertThat(granted(factory(true).hasAuthority(PLAIN), service)).isTrue();
    }

    @Test
    void workerActorsAreNotAskedForMfa() {
        MepAuthenticationToken actor = new MepAuthenticationToken(new SystemActor("job:x", Set.of(SENSITIVE)));

        assertThat(granted(factory(true).hasAuthority(SENSITIVE), actor)).isTrue();
    }

    @Test
    void disabledMfaChangesNothing() {
        assertThat(granted(factory(false).hasAuthority(SENSITIVE), user(false, SENSITIVE)))
                .isTrue();
    }
}
