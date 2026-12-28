package vn.mep.reporting.internal.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.PermissionGrant;

/** Phạm vi đơn vị và quyền xem giá vốn của báo cáo (thiết kế GĐ 5 mục 2.4, TK-3). */
class ReportScopesTest {

    private static final String SALES = "reporting.sales:read";
    private static final String COST = ReportScopes.COST_PERMISSION;

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID SHOP = UUID.randomUUID();
    private static final UUID FACTORY = UUID.randomUUID();

    /** Công ty có chi nhánh (dưới nó một cửa hàng) và nhà máy. */
    private static final Map<UUID, Set<UUID>> TREE = Map.of(
            COMPANY, Set.of(COMPANY, BRANCH, SHOP, FACTORY),
            BRANCH, Set.of(BRANCH, SHOP),
            SHOP, Set.of(SHOP),
            FACTORY, Set.of(FACTORY));

    private final MasterDataApi masterData = mock(MasterDataApi.class);
    private final ReportScopes scopes = new ReportScopes(masterData, new TreeScopes());

    @BeforeEach
    void setUp() {
        when(masterData.orgUnitsWithin(anyCollection())).thenAnswer(call -> {
            Collection<UUID> roots = call.getArgument(0);
            Map<UUID, Set<UUID>> within = new HashMap<>();
            roots.stream().filter(TREE::containsKey).forEach(root -> within.put(root, TREE.get(root)));
            return within;
        });
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void tenantWideGrantSeesTheWholeTenant() {
        signIn(new PermissionGrant(SALES, null), new PermissionGrant(COST, null));

        ReportScope scope = scopes.resolve(SALES, null);

        assertThat(scope.wholeTenant()).isTrue();
        assertThat(scope.costVisible()).isTrue();
    }

    @Test
    void unitGrantSeesThatUnitAndEverythingBelow() {
        signIn(new PermissionGrant(SALES, BRANCH));

        ReportScope scope = scopes.resolve(SALES, null);

        assertThat(scope.orgUnitIds()).containsExactlyInAnyOrder(BRANCH, SHOP);
        assertThat(scope.costVisible()).as("không giữ quyền giá vốn ở đâu").isFalse();
    }

    @Test
    void costIsHiddenUnlessTheCostGrantCoversEverythingShown() {
        signIn(new PermissionGrant(SALES, null), new PermissionGrant(COST, BRANCH));

        assertThat(scopes.resolve(SALES, null).costVisible())
                .as("cả doanh nghiệp")
                .isFalse();
        assertThat(scopes.resolve(SALES, COMPANY).costVisible()).as("công ty").isFalse();
        assertThat(scopes.resolve(SALES, FACTORY).costVisible()).as("nhà máy").isFalse();
        assertThat(scopes.resolve(SALES, BRANCH).costVisible()).as("chi nhánh").isTrue();
        assertThat(scopes.resolve(SALES, SHOP).costVisible())
                .as("cửa hàng của chi nhánh")
                .isTrue();
    }

    @Test
    void filteringOutsideTheGrantIsForbidden() {
        signIn(new PermissionGrant(SALES, BRANCH));

        assertThat(scopes.resolve(SALES, SHOP).orgUnitIds()).containsExactly(SHOP);
        assertRejected(FACTORY, CommonErrorCode.FORBIDDEN);
        assertRejected(COMPANY, CommonErrorCode.FORBIDDEN);
        // Đơn vị không có thật cũng ra 403 với người bị giới hạn: không cho dò đơn vị nào tồn tại.
        assertRejected(UUID.randomUUID(), CommonErrorCode.FORBIDDEN);
    }

    @Test
    void unknownUnitIsAValidationErrorForATenantWideUser() {
        signIn(new PermissionGrant(SALES, null));

        assertRejected(UUID.randomUUID(), CommonErrorCode.VALIDATION);
    }

    private void assertRejected(UUID orgUnitId, CommonErrorCode expected) {
        assertThatThrownBy(() -> scopes.resolve(SALES, orgUnitId))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
    }

    private static void signIn(PermissionGrant... grants) {
        CurrentUser user = new CurrentUser(UUID.randomUUID(), UUID.randomUUID(), "bao.cao", "Báo Cáo", Set.of(grants));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(user, null));
    }

    /** Phạm vi của quyền theo {@link #TREE}; bản thật ở {@code platform} có test riêng ({@code GrantDataScopesTest}). */
    private static final class TreeScopes implements DataScopes {

        @Override
        public DataScope of(String permission) {
            Set<UUID> units = new HashSet<>();
            for (PermissionGrant grant : CurrentUser.require().grants()) {
                if (grant.permission().equals(permission)) {
                    if (grant.orgUnitId() == null) {
                        return DataScope.ALL;
                    }
                    units.addAll(TREE.getOrDefault(grant.orgUnitId(), Set.of()));
                }
            }
            return new DataScope(units);
        }

        @Override
        public Map<String, DataScope> of(Collection<String> permissions) {
            return permissions.stream().collect(Collectors.toMap(permission -> permission, this::of));
        }
    }
}
