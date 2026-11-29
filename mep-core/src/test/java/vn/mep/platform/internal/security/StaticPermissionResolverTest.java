package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mep.platform.kernel.PermissionGrant;

class StaticPermissionResolverTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID CONFIGURED_USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    private static final UUID OTHER_USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a2");

    private final StaticPermissionResolver resolver = new StaticPermissionResolver(new MepSecurityProperties(
            "mep-core",
            List.of(),
            Duration.ofSeconds(60),
            Map.of(CONFIGURED_USER, List.of("sales.order:read", "sales.order:create")),
            Map.of(),
            List.of("mep-web"),
            null));

    @Test
    void configuredUserGetsEachPermissionOnWholeTenant() {
        Set<PermissionGrant> grants = resolver.grantsOf(TENANT, CONFIGURED_USER);

        assertThat(grants)
                .containsExactlyInAnyOrder(
                        new PermissionGrant("sales.order:read", null), new PermissionGrant("sales.order:create", null));
    }

    @Test
    void unconfiguredUserHasNoGrants() {
        assertThat(resolver.grantsOf(TENANT, OTHER_USER)).isEmpty();
    }
}
