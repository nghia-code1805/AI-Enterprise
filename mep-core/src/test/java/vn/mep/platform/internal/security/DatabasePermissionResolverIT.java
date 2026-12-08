package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.asTenant;
import static vn.mep.testsupport.TenantFixtures.runAsTenant;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.SqlStates;

/**
 * Nạp quyền từ bảng {@code plt} (ADR 0020) và các ràng buộc của chính các bảng đó, trên PostgreSQL thật: grant theo
 * từng lần giao vai trò kèm phạm vi đơn vị, người dùng bị vô hiệu hóa hoặc chưa có hồ sơ không có quyền, RLS tách
 * tenant, khóa duy nhất {@code nulls not distinct}, khóa ngoại ghép chặn giao vai trò chéo tenant, và danh mục quyền
 * không ghi được bằng role của ứng dụng. Mọi test dùng chung một database nên mỗi test tự sinh id và tên vai trò riêng.
 */
@MepIntegrationTest
class DatabasePermissionResolverIT {

    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    PlatformTransactionManager transactionManager;

    /** Bean thật của ứng dụng (có cache): chứng minh bảng là nguồn quyền đã nối vào cấu hình bảo mật. */
    @Autowired
    PermissionResolver applicationResolver;

    @Test
    void grantsFollowEachRoleAssignmentWithItsScope() {
        UUID user = newUser(TENANT_A, "ACTIVE");
        UUID unit = UUID.randomUUID();
        UUID wholeTenantRole = newRole(TENANT_A, "sales.order:read", "sales.order:approve");
        UUID unitRole = newRole(TENANT_A, "sales.quote:create");
        assign(TENANT_A, user, wholeTenantRole, null);
        assign(TENANT_A, user, unitRole, unit);

        var grants = grantsOf(TENANT_A, user);

        assertThat(grants)
                .containsExactlyInAnyOrder(
                        new PermissionGrant("sales.order:read", null),
                        new PermissionGrant("sales.order:approve", null),
                        new PermissionGrant("sales.quote:create", unit));
    }

    @Test
    void applicationBeanReadsGrantsFromTables() {
        UUID user = newUser(TENANT_A, "ACTIVE");
        assign(TENANT_A, user, newRole(TENANT_A, "sales.order:approve"), null);

        var grants = TenantContext.callAs(TENANT_A, user, () -> applicationResolver.grantsOf(TENANT_A, user));

        assertThat(grants).containsExactly(new PermissionGrant("sales.order:approve", null));
    }

    @Test
    void sameRoleAssignedToTwoUnitsGivesOneGrantPerUnit() {
        UUID user = newUser(TENANT_A, "ACTIVE");
        UUID unitOne = UUID.randomUUID();
        UUID unitTwo = UUID.randomUUID();
        UUID role = newRole(TENANT_A, "sales.order:read");
        assign(TENANT_A, user, role, unitOne);
        assign(TENANT_A, user, role, unitTwo);

        var grants = grantsOf(TENANT_A, user);

        assertThat(grants)
                .containsExactlyInAnyOrder(
                        new PermissionGrant("sales.order:read", unitOne),
                        new PermissionGrant("sales.order:read", unitTwo));
    }

    @Test
    void disabledUserHasNoGrantsAndReactivationRestoresThem() {
        UUID user = newUser(TENANT_A, "ACTIVE");
        assign(TENANT_A, user, newRole(TENANT_A, "sales.order:read"), null);
        assertThat(grantsOf(TENANT_A, user)).hasSize(1);

        setStatus(TENANT_A, user, "DISABLED");
        assertThat(grantsOf(TENANT_A, user)).isEmpty();

        setStatus(TENANT_A, user, "ACTIVE");
        assertThat(grantsOf(TENANT_A, user)).hasSize(1);
    }

    @Test
    void userWithoutProfileOrWithoutRolesHasNoGrants() {
        UUID withoutRoles = newUser(TENANT_A, "ACTIVE");

        assertThat(grantsOf(TENANT_A, UUID.randomUUID())).isEmpty();
        assertThat(grantsOf(TENANT_A, withoutRoles)).isEmpty();
    }

    @Test
    void anotherTenantNeverSeesTheGrants() {
        UUID user = newUser(TENANT_A, "ACTIVE");
        assign(TENANT_A, user, newRole(TENANT_A, "sales.order:read"), null);

        // Cùng sub nhưng hỏi dưới tenant B (token của tenant B mang sub trùng): không có quyền nào.
        var asB = grantsOf(TENANT_B, user);

        assertThat(asB).isEmpty();
    }

    @Test
    void rolesOfOtherTenantAreInvisibleAndNameIsUniquePerTenant() {
        String name = "role-" + shortId();
        insertRole(TENANT_A, UUID.randomUUID(), name);
        insertRole(TENANT_B, UUID.randomUUID(), name);

        long seenByA = asTenant(TENANT_A, () -> tx.execute(status -> count("plt.role", "name = :n", name)));
        Throwable duplicate = catchThrowable(() -> insertRole(TENANT_A, UUID.randomUUID(), name));

        assertThat(seenByA).isEqualTo(1);
        assertThat(SqlStates.of(duplicate)).isEqualTo("23505");
    }

    @Test
    void sameAssignmentCannotBeRepeatedEvenWhenScopeIsWholeTenant() {
        UUID user = newUser(TENANT_A, "ACTIVE");
        UUID role = newRole(TENANT_A, "sales.order:read");
        UUID unit = UUID.randomUUID();
        assign(TENANT_A, user, role, null);
        assign(TENANT_A, user, role, unit);

        Throwable wholeTenantAgain = catchThrowable(() -> assign(TENANT_A, user, role, null));
        Throwable unitAgain = catchThrowable(() -> assign(TENANT_A, user, role, unit));

        assertThat(SqlStates.of(wholeTenantAgain)).isEqualTo("23505");
        assertThat(SqlStates.of(unitAgain)).isEqualTo("23505");
    }

    @Test
    void roleOfAnotherTenantCannotBeAssigned() {
        UUID user = newUser(TENANT_A, "ACTIVE");
        UUID roleOfB = newRole(TENANT_B, "sales.order:read");

        Throwable thrown = catchThrowable(() -> assign(TENANT_A, user, roleOfB, null));

        assertThat(SqlStates.of(thrown)).isEqualTo("23503");
    }

    @Test
    void permissionCatalogIsReadableButNotWritableByTheApplicationRole() {
        long readable = asTenant(
                TENANT_A,
                () -> tx.execute(status -> jdbc.sql("select count(*) from plt.permission where code = :c")
                        .param("c", "sales.order:approve")
                        .query(Long.class)
                        .single()));
        Throwable insert = catchThrowable(() -> asTenant(
                TENANT_A,
                () -> tx.execute(status -> jdbc.sql(
                                "insert into plt.permission (id, code, module, feature, action, sensitive, description)"
                                        + " values (:id, 'sales.order:cancel', 'sales', 'order', 'cancel', false, 'x')")
                        .param("id", UUID.randomUUID())
                        .update())));
        Throwable update = catchThrowable(() -> asTenant(
                TENANT_A,
                () -> tx.execute(status -> jdbc.sql("update plt.permission set sensitive = true where code = :c")
                        .param("c", "sales.order:approve")
                        .update())));

        assertThat(readable).isEqualTo(1);
        assertThat(SqlStates.of(insert)).isEqualTo("42501");
        assertThat(SqlStates.of(update)).isEqualTo("42501");
    }

    @Test
    void permissionCodeMustMatchItsPartsAndTheActionSet() {
        var owner = MepPostgres.jdbcAs(MepPostgres.OWNER);
        String insert = "insert into plt.permission (id, code, module, feature, action, sensitive, description)"
                + " values (gen_random_uuid(), ?, ?, ?, ?, false, 'x')";

        Throwable mismatch =
                catchThrowable(() -> owner.update(insert, "sales.order:cancel", "sales", "quote", "cancel"));
        Throwable unknownAction =
                catchThrowable(() -> owner.update(insert, "sales.order:manage", "sales", "order", "manage"));

        assertThat(SqlStates.of(mismatch)).isEqualTo("23514");
        assertThat(SqlStates.of(unknownAction)).isEqualTo("23514");
    }

    /** Gọi bộ nạp như {@code MepJwtAuthenticationConverter}: bên trong {@code TenantContext} của người dùng, ngoài transaction. */
    private Set<PermissionGrant> grantsOf(UUID tenant, UUID user) {
        DatabasePermissionResolver resolver = new DatabasePermissionResolver(jdbc, transactionManager);
        return TenantContext.callAs(tenant, user, () -> resolver.grantsOf(tenant, user));
    }

    private UUID newUser(UUID tenant, String status) {
        UUID id = UUID.randomUUID();
        runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(s -> jdbc.sql(
                                "insert into plt.app_user (id, tenant_id, display_name, status, version, created_at,"
                                        + " created_by, updated_at, updated_by)"
                                        + " values (:id, :t, :n, :s, 0, :now, :u, :now, :u)")
                        .param("id", id)
                        .param("t", tenant)
                        .param("n", "Người dùng " + shortId())
                        .param("s", status)
                        .param("now", Timestamp.from(NOW))
                        .param("u", TenantContext.SYSTEM_USER_ID)
                        .update()));
        return id;
    }

    private void setStatus(UUID tenant, UUID user, String status) {
        runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(s -> jdbc.sql("update plt.app_user set status = :s where id = :id")
                        .param("s", status)
                        .param("id", user)
                        .update()));
    }

    /** Tạo vai trò của tenant cùng các quyền (theo mã trong danh mục) và trả id vai trò. */
    private UUID newRole(UUID tenant, String... permissionCodes) {
        UUID role = UUID.randomUUID();
        insertRole(tenant, role, "role-" + shortId());
        runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(s -> {
                    for (String code : permissionCodes) {
                        jdbc.sql("insert into plt.role_permission (id, tenant_id, role_id, permission_id, version,"
                                        + " created_at, created_by, updated_at, updated_by)"
                                        + " select :id, :t, :r, p.id, 0, :now, :u, :now, :u"
                                        + " from plt.permission p where p.code = :c")
                                .param("id", UUID.randomUUID())
                                .param("t", tenant)
                                .param("r", role)
                                .param("c", code)
                                .param("now", Timestamp.from(NOW))
                                .param("u", TenantContext.SYSTEM_USER_ID)
                                .update();
                    }
                }));
        return role;
    }

    private void insertRole(UUID tenant, UUID id, String name) {
        runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(s -> jdbc.sql(
                                "insert into plt.role (id, tenant_id, name, version, created_at, created_by, updated_at,"
                                        + " updated_by) values (:id, :t, :n, 0, :now, :u, :now, :u)")
                        .param("id", id)
                        .param("t", tenant)
                        .param("n", name)
                        .param("now", Timestamp.from(NOW))
                        .param("u", TenantContext.SYSTEM_USER_ID)
                        .update()));
    }

    private void assign(UUID tenant, UUID user, UUID role, @Nullable UUID orgUnit) {
        runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(s -> jdbc.sql(
                                "insert into plt.user_role (id, tenant_id, user_id, role_id, org_unit_id, version,"
                                        + " created_at, created_by, updated_at, updated_by)"
                                        + " values (:id, :t, :user, :role, :unit, 0, :now, :u, :now, :u)")
                        .param("id", UUID.randomUUID())
                        .param("t", tenant)
                        .param("user", user)
                        .param("role", role)
                        .param("unit", orgUnit)
                        .param("now", Timestamp.from(NOW))
                        .param("u", TenantContext.SYSTEM_USER_ID)
                        .update()));
    }

    private long count(String table, String where, String name) {
        return jdbc.sql("select count(*) from " + table + " where " + where)
                .param("n", name)
                .query(Long.class)
                .single();
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
