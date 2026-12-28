package vn.mep.platform.internal.scope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.PermissionGrant;

/** Phạm vi của quyền (ADR 0074): pháp nhân P có chi nhánh A (kho A1) và chi nhánh B. */
class GrantDataScopesTest {

    private static final UUID P = UUID.randomUUID();
    private static final UUID A = UUID.randomUUID();
    private static final UUID A1 = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private static final Map<UUID, Set<UUID>> TREE =
            Map.of(P, Set.of(P, A, A1, B), A, Set.of(A, A1), A1, Set.of(A1), B, Set.of(B));

    private final OrgUnitDirectory orgUnits = mock(OrgUnitDirectory.class);
    private final GrantDataScopes scopes = new GrantDataScopes(orgUnits);

    @BeforeEach
    void tree() {
        when(orgUnits.withDescendants(any()))
                .thenAnswer(call -> call.<Collection<UUID>>getArgument(0).stream()
                        .filter(TREE::containsKey)
                        .collect(Collectors.toMap(id -> id, id -> Objects.requireNonNull(TREE.get(id)))));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aGrantCoversItsUnitAndEverythingBelow() {
        signIn(new PermissionGrant("sales.order:read", A));
        DataScope scope = scopes.of("sales.order:read");
        assertThat(scope.units()).containsExactlyInAnyOrder(A, A1);
        assertThat(scope.contains(A1)).isTrue();
        assertThat(scope.contains(B)).isFalse();
        assertThat(scope.contains(P)).as("không lên cấp trên").isFalse();
    }

    @Test
    void aGrantWithoutUnitCoversTheWholeCompanyEvenNextToANarrowOne() {
        signIn(new PermissionGrant("sales.order:read", A), new PermissionGrant("sales.order:read", null));
        assertThat(scopes.of("sales.order:read").isAll()).isTrue();
    }

    @Test
    void eachPermissionHasItsOwnScope() {
        signIn(
                new PermissionGrant("sales.order:read", P),
                new PermissionGrant("sales.order:approve", A1),
                new PermissionGrant("sales.order:approve", B));
        Map<String, DataScope> found =
                scopes.of(List.of("sales.order:read", "sales.order:approve", "sales.quote:read"));
        assertThat(found).hasSize(3);
        assertThat(found.get("sales.order:read").units()).containsExactlyInAnyOrder(P, A, A1, B);
        assertThat(found.get("sales.order:approve").units()).containsExactlyInAnyOrder(A1, B);
        assertThat(found.get("sales.quote:read").units()).as("không giữ quyền").isEmpty();
    }

    /** Đơn vị lạ (của doanh nghiệp khác) không mở ra gì. */
    @Test
    void anUnknownUnitCoversNothing() {
        signIn(new PermissionGrant("sales.order:read", UUID.randomUUID()));
        assertThat(scopes.of("sales.order:read").units()).isEmpty();
    }

    @Test
    void withoutASignedInUserNothingIsFiltered() {
        assertThat(scopes.of("sales.order:read").isAll()).isTrue();
    }

    private static void signIn(PermissionGrant... grants) {
        SecurityContextHolder.getContext()
                .setAuthentication(new MepAuthenticationToken(
                        new CurrentUser(UUID.randomUUID(), UUID.randomUUID(), "u", "u", Set.of(grants))));
    }
}
