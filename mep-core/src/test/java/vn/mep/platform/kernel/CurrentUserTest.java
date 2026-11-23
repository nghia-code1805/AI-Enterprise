package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;

class CurrentUserTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    private static final UUID ORG_UNIT = UUID.fromString("0193a000-0000-7000-8000-0000000000c1");

    private final CurrentUser user = new CurrentUser(
            USER,
            TENANT,
            "sales.a",
            "Sales A",
            Set.of(
                    new PermissionGrant("sales.order:read", null),
                    new PermissionGrant("sales.order:approve", ORG_UNIT)));

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void hasPermissionAtAnyScope() {
        assertThat(user.hasPermission("sales.order:read")).isTrue();
        assertThat(user.hasPermission("sales.order:approve")).isTrue();
        assertThat(user.hasPermission("sales.order:cancel")).isFalse();
    }

    @Test
    void grantsAreCopiedDefensively() {
        Set<PermissionGrant> source = new HashSet<>();
        CurrentUser copy = new CurrentUser(USER, TENANT, "sales.a", "Sales A", source);

        source.add(new PermissionGrant("sales.order:read", null));

        assertThat(copy.hasPermission("sales.order:read")).isFalse();
    }

    @Test
    void currentIsEmptyWithoutAuthentication() {
        assertThat(CurrentUser.current()).isEmpty();
    }

    @Test
    void currentReadsPrincipalOfSecurityContext() {
        SecurityContextHolder.getContext().setAuthentication(new MepAuthenticationToken(user));

        assertThat(CurrentUser.current()).contains(user);
        assertThat(CurrentUser.require()).isEqualTo(user);
    }

    @Test
    void currentIsEmptyForServiceClientPrincipal() {
        SecurityContextHolder.getContext()
                .setAuthentication(new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of())));

        assertThat(CurrentUser.current()).isEmpty();
    }

    @Test
    void requireFailsWithoutUser() {
        assertThatIllegalStateException()
                .isThrownBy(CurrentUser::require)
                .withMessageContaining("người dùng đăng nhập");
    }

    @Test
    void blankPermissionIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new PermissionGrant(" ", null));
    }
}
