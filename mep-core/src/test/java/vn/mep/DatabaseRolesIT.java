package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static vn.mep.testsupport.MepSchemas.MODULE_SCHEMAS;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.SqlStates;

/**
 * Kiểm tra mô hình role của database (ADR 0011): ứng dụng chạy bằng {@code mep_app} không bỏ qua Row-Level Security,
 * Flyway chạy bằng {@code mep_owner} nên là chủ mọi schema, còn {@code mep_app} và {@code mep_readonly}
 * chỉ được dùng schema, không tạo được đối tượng trong đó.
 */
@MepIntegrationTest
class DatabaseRolesIT {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void applicationConnectsAsMepAppWithoutBypassingRls() {
        Map<String, Object> role = jdbc.queryForMap(
                "select current_user as name, r.rolsuper, r.rolbypassrls from pg_roles r where r.rolname = current_user");

        assertThat(role)
                .containsEntry("name", "mep_app")
                .containsEntry("rolsuper", false)
                .containsEntry("rolbypassrls", false);
    }

    /**
     * Không chỉ role của ứng dụng: cả ba role ({@code mep_owner}, {@code mep_app}, {@code mep_readonly}) đều không
     * được là superuser hay có {@code BYPASSRLS}, vì hai thuộc tính này bỏ qua RLS ở mọi bảng (ADR 0011).
     */
    @Test
    void everyRoleIsNeitherSuperuserNorBypassRls() {
        List<Map<String, Object>> roles = jdbc.queryForList(
                "select rolname, rolsuper, rolbypassrls from pg_roles where rolname in ('mep_owner', 'mep_app', 'mep_readonly')");

        assertThat(roles)
                .extracting(role -> role.get("rolname"))
                .containsExactlyInAnyOrder("mep_owner", "mep_app", "mep_readonly");
        assertThat(roles)
                .allSatisfy(role ->
                        assertThat(role).containsEntry("rolsuper", false).containsEntry("rolbypassrls", false));
    }

    @Test
    void flywayRunsAsOwnerOfEveryModuleSchema() {
        Map<String, String> ownerBySchema = jdbc
                .query(
                        "select nspname, pg_get_userbyid(nspowner) as owner from pg_namespace where nspname = any(?::text[])",
                        ps -> ps.setArray(1, ps.getConnection().createArrayOf("text", MODULE_SCHEMAS.toArray())),
                        (rs, rowNum) -> Map.entry(rs.getString("nspname"), rs.getString("owner")))
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        assertThat(ownerBySchema).containsOnlyKeys(MODULE_SCHEMAS);
        assertThat(ownerBySchema.values()).containsOnly("mep_owner");
    }

    @Test
    void appAndReadonlyRolesCanUseButNotCreateInEveryModuleSchema() {
        for (String schema : MODULE_SCHEMAS) {
            // bi chỉ có view của báo cáo, đọc bằng mep_readonly: mep_app không có quyền nào ở đó (ADR 0060).
            assertThat(hasSchemaPrivilege("mep_app", schema, "USAGE"))
                    .as("mep_app USAGE %s", schema)
                    .isEqualTo(!schema.equals("bi"));
            assertThat(hasSchemaPrivilege("mep_readonly", schema, "USAGE"))
                    .as("mep_readonly USAGE %s", schema)
                    .isTrue();
            assertThat(hasSchemaPrivilege("mep_app", schema, "CREATE"))
                    .as("mep_app CREATE %s", schema)
                    .isFalse();
            assertThat(hasSchemaPrivilege("mep_readonly", schema, "CREATE"))
                    .as("mep_readonly CREATE %s", schema)
                    .isFalse();
        }
    }

    @Test
    void defaultPrivilegesGrantDmlToAppAndSelectToReadonly() {
        Map<String, String> aclBySchema = jdbc
                .query(
                        "select n.nspname, d.defaclacl::text as acl from pg_default_acl d"
                                + " join pg_namespace n on n.oid = d.defaclnamespace"
                                + " where d.defaclobjtype = 'r' and pg_get_userbyid(d.defaclrole) = 'mep_owner'",
                        (rs, rowNum) -> Map.entry(rs.getString("nspname"), rs.getString("acl")))
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        assertThat(aclBySchema).containsKeys(MODULE_SCHEMAS.toArray(String[]::new));
        assertThat(aclBySchema.remove("bi"))
                .as("quyền mặc định trên view của schema bi")
                .contains("mep_readonly=r/mep_owner")
                .doesNotContain("mep_app");
        aclBySchema.forEach((schema, acl) -> assertThat(acl)
                .as("quyền mặc định trên bảng của schema %s", schema)
                .contains("mep_app=arwd/mep_owner", "mep_readonly=r/mep_owner"));
    }

    /**
     * {@code plt.idempotency_record} chép thân phản hồi của mọi {@code POST} (bản sao bóng của dữ liệu nghiệp vụ): role
     * báo cáo không có lý do đọc nó nên migration tạo bảng thu {@code select} của {@code mep_readonly}, còn
     * {@code mep_app} vẫn có đủ DML để lưu và phát lại phản hồi. Bảng khác (ví dụ {@code tst.sample_document}) vẫn theo
     * quyền mặc định, để thấy {@code revoke} chỉ nhắm đúng bảng này.
     */
    @Test
    void readonlyCannotSelectIdempotencyRecordButAppKeepsDml() {
        assertThat(hasTablePrivilege("mep_readonly", "plt.idempotency_record", "SELECT"))
                .as("mep_readonly SELECT plt.idempotency_record")
                .isFalse();
        for (String privilege : List.of("SELECT", "INSERT", "UPDATE", "DELETE")) {
            assertThat(hasTablePrivilege("mep_app", "plt.idempotency_record", privilege))
                    .as("mep_app %s plt.idempotency_record", privilege)
                    .isTrue();
        }
        assertThat(hasTablePrivilege("mep_readonly", "tst.sample_document", "SELECT"))
                .as("mep_readonly SELECT tst.sample_document")
                .isTrue();

        JdbcTemplate readonly = MepPostgres.jdbcAs(MepPostgres.READONLY);
        assertThatThrownBy(() -> readonly.queryForObject("select count(*) from plt.idempotency_record", Long.class))
                .isInstanceOf(DataAccessException.class)
                .satisfies(denied -> assertThat(SqlStates.of(denied)).isEqualTo("42501"));
        assertThat(readonly.queryForObject("select count(*) from tst.sample_document", Long.class))
                .isNotNull();
    }

    /**
     * Bảng chép nguyên nội dung sự kiện outbox ({@code plt.outbox_event} và hàng đợi của bộ hạch toán
     * {@code acc.posting_event}, ADR 0033) mang dữ liệu nghiệp vụ của mọi loại sự kiện, kể cả lương: role báo cáo không đọc.
     */
    @Test
    void readonlyCannotSelectEventPayloadCopies() {
        for (String table : List.of("plt.outbox_event", "acc.posting_event")) {
            assertThat(hasTablePrivilege("mep_readonly", table, "SELECT"))
                    .as("mep_readonly SELECT %s", table)
                    .isFalse();
        }
        assertThat(hasTablePrivilege("mep_app", "acc.posting_event", "SELECT")).isTrue();
    }

    /**
     * Database {@code keycloak} (ADR 0013) tách hẳn khỏi database nghiệp vụ: ba role {@code mep_*} không kết nối, không
     * tạo bảng tạm được ở đó (PUBLIC bị thu CONNECT và TEMP ở {@code infra/db/init/02-keycloak.sql}), còn chủ của nó là
     * role {@code keycloak} vẫn giữ quyền của chủ.
     */
    @Test
    void mepRolesCannotConnectToKeycloakDatabaseButItsOwnerCan() {
        for (String role : List.of("mep_owner", "mep_app", "mep_readonly")) {
            assertThat(hasDatabasePrivilege(role, "keycloak", "CONNECT"))
                    .as("%s CONNECT keycloak", role)
                    .isFalse();
            assertThat(hasDatabasePrivilege(role, "keycloak", "TEMPORARY"))
                    .as("%s TEMPORARY keycloak", role)
                    .isFalse();
        }
        assertThat(hasDatabasePrivilege("keycloak", "keycloak", "CONNECT")).isTrue();
        assertThat(hasDatabasePrivilege("keycloak", "keycloak", "CREATE")).isTrue();
    }

    /**
     * Chiều ngược lại: role {@code keycloak} không dùng được schema nghiệp vụ nào, nên không đọc được bảng nào của MEP
     * (từ {@code 03-cross-tenant.sql} nó cũng không còn kết nối được database {@code mep}: PUBLIC bị thu CONNECT).
     */
    @Test
    void keycloakRoleHasNoAccessToModuleSchemas() {
        for (String schema : MODULE_SCHEMAS) {
            assertThat(hasSchemaPrivilege("keycloak", schema, "USAGE"))
                    .as("keycloak USAGE %s", schema)
                    .isFalse();
            assertThat(hasSchemaPrivilege("keycloak", schema, "CREATE"))
                    .as("keycloak CREATE %s", schema)
                    .isFalse();
        }
    }

    /**
     * Role {@code mep_cross_tenant} (ADR 0016) là role duy nhất bỏ qua RLS để hàm {@code SECURITY DEFINER} đa tenant đọc
     * chéo tenant: không đăng nhập được, không phải superuser, không thừa hưởng quyền của role nào. Ba role {@code mep_*}
     * còn lại vẫn không bỏ qua RLS ({@link #everyRoleIsNeitherSuperuserNorBypassRls()}).
     */
    @Test
    void crossTenantRoleCannotLogInButBypassesRls() {
        Map<String, Object> role = jdbc.queryForMap("select rolcanlogin, rolbypassrls, rolsuper, rolinherit,"
                + " rolcreatedb, rolcreaterole from pg_roles where rolname = 'mep_cross_tenant'");

        assertThat(role)
                .containsEntry("rolcanlogin", false)
                .containsEntry("rolbypassrls", true)
                .containsEntry("rolsuper", false)
                .containsEntry("rolinherit", false)
                .containsEntry("rolcreatedb", false)
                .containsEntry("rolcreaterole", false);
    }

    /**
     * Chỉ {@code mep_owner} là thành viên của {@code mep_cross_tenant}, và chỉ để {@code SET ROLE} (đổi chủ hoặc thay hàm
     * trong migration): không thừa hưởng quyền của nó, nên Flyway chạy migration thường vẫn chịu RLS.
     */
    @Test
    void onlyOwnerMayAssumeCrossTenantRoleAndDoesNotInheritIt() {
        List<Map<String, Object>> members = jdbc.queryForList("select pg_get_userbyid(m.member) as member,"
                + " m.inherit_option, m.set_option, m.admin_option from pg_auth_members m"
                + " where m.roleid = 'mep_cross_tenant'::regrole");

        assertThat(members)
                .singleElement()
                .satisfies(member -> assertThat(member)
                        .containsEntry("member", "mep_owner")
                        .containsEntry("inherit_option", false)
                        .containsEntry("set_option", true)
                        .containsEntry("admin_option", false));
        assertThat(roleHasPrivilege("mep_owner", "mep_cross_tenant", "SET")).isTrue();
        assertThat(roleHasPrivilege("mep_owner", "mep_cross_tenant", "USAGE")).isFalse();
    }

    @Test
    void appCannotAssumeCrossTenantRole() {
        for (String role : List.of(MepPostgres.APP, MepPostgres.READONLY)) {
            JdbcTemplate connection = MepPostgres.jdbcAs(role);

            assertThatThrownBy(() -> connection.execute("set role mep_cross_tenant"))
                    .as("%s SET ROLE mep_cross_tenant", role)
                    .isInstanceOf(DataAccessException.class)
                    .satisfies(denied -> assertThat(SqlStates.of(denied)).isEqualTo("42501"));
        }
    }

    /**
     * Mặc định PostgreSQL cho PUBLIC {@code CONNECT} và {@code TEMPORARY} trên database mới. {@code 03-cross-tenant.sql}
     * thu cả hai: role nào được tạo thêm (kể cả {@code keycloak}, không có quyền riêng nào ở đây) không tự kết nối được,
     * và không role ứng dụng nào tạo được schema tạm để chiếm {@code search_path} của hàm {@code SECURITY DEFINER}.
     * {@code datacl} null nghĩa là còn mặc định (PUBLIC có đủ quyền), nên phải khẳng định nó đã được ghi.
     */
    @Test
    void publicHasNoConnectOrTemp() {
        assertThat(jdbc.queryForObject(
                        "select datacl is not null from pg_database where datname = current_database()", Boolean.class))
                .as("datacl đã được ghi tường minh (không còn mặc định)")
                .isTrue();
        List<String> publicPrivileges = jdbc.queryForList(
                "select a.privilege_type from pg_database d cross join lateral aclexplode(d.datacl) a"
                        + " where d.datname = current_database() and a.grantee = 0",
                String.class);
        assertThat(publicPrivileges).doesNotContain("CONNECT", "TEMPORARY");

        String database = jdbc.queryForObject("select current_database()", String.class);
        assertThat(hasDatabasePrivilege("keycloak", database, "CONNECT")).isFalse();
        assertThat(hasDatabasePrivilege("keycloak", database, "TEMPORARY")).isFalse();
        for (String role : List.of("mep_owner", "mep_app", "mep_readonly")) {
            assertThat(hasDatabasePrivilege(role, database, "CONNECT"))
                    .as("%s CONNECT %s", role, database)
                    .isTrue();
        }
    }

    /**
     * Ứng dụng và báo cáo không tạo được bảng tạm; {@code mep_owner} (Flyway, vai trò tin cậy nhất) giữ {@code TEMPORARY}
     * cho migration dữ liệu cần bảng trung gian.
     */
    @Test
    void onlyOwnerKeepsTemporaryPrivilege() {
        String database = jdbc.queryForObject("select current_database()", String.class);

        assertThat(hasDatabasePrivilege("mep_owner", database, "TEMPORARY")).isTrue();
        assertThat(hasDatabasePrivilege("mep_app", database, "TEMPORARY")).isFalse();
        assertThat(hasDatabasePrivilege("mep_readonly", database, "TEMPORARY")).isFalse();
        for (String role : List.of(MepPostgres.APP, MepPostgres.READONLY)) {
            JdbcTemplate connection = MepPostgres.jdbcAs(role);

            assertThatThrownBy(() -> connection.execute("create temp table probe_temp (id int)"))
                    .as("%s tạo bảng tạm", role)
                    .isInstanceOf(DataAccessException.class)
                    .satisfies(denied -> assertThat(SqlStates.of(denied)).isEqualTo("42501"));
        }
    }

    /**
     * Hàm dọn {@code plt.idempotency_record} là hàm {@code SECURITY DEFINER} đa tenant đầu tiên: ứng dụng ({@code mep_app})
     * gọi được và chỉ nó (cùng chủ hàm) có {@code EXECUTE}, không PUBLIC. Gọi với mốc 1970 để không xóa dòng nào của test khác.
     */
    @Test
    void appCanExecutePurgeFunction() {
        String function = "plt.purge_idempotency_records(timestamptz, integer)";

        Map<String, Object> definition = jdbc.queryForMap(
                "select pg_get_userbyid(p.proowner) as owner, p.prosecdef, p.proconfig::text as config"
                        + " from pg_proc p where p.oid = ?::regprocedure",
                function);
        assertThat(definition)
                .containsEntry("owner", "mep_cross_tenant")
                .containsEntry("prosecdef", true)
                .containsEntry("config", "{\"search_path=pg_catalog, pg_temp\"}");
        List<String> grantees = jdbc.queryForList(
                "select coalesce(r.rolname, 'PUBLIC') from pg_proc p cross join lateral aclexplode(p.proacl) a"
                        + " left join pg_roles r on r.oid = a.grantee where p.oid = ?::regprocedure",
                String.class,
                function);
        assertThat(grantees).containsExactlyInAnyOrder("mep_cross_tenant", "mep_app");

        assertThat(jdbc.queryForObject(
                        "select has_function_privilege('mep_app', ?, 'EXECUTE')", Boolean.class, function))
                .isTrue();
        Integer purged = jdbc.queryForObject(
                "select plt.purge_idempotency_records('1970-01-01T00:00:00Z'::timestamptz, 1)", Integer.class);
        assertThat(purged).isZero();
    }

    /** Role báo cáo không gọi được hàm đa tenant nào: đó là cách đọc chéo tenant, chỉ dành cho worker của ứng dụng. */
    @Test
    void readonlyCannotExecuteCrossTenantFunctions() {
        List<String> definerFunctions = jdbc.queryForList(
                "select p.oid::regprocedure::text from pg_proc p join pg_namespace n on n.oid = p.pronamespace"
                        + " where p.prosecdef and n.nspname = any(?::text[])",
                String.class,
                (Object) MODULE_SCHEMAS.toArray(String[]::new));

        assertThat(definerFunctions).anyMatch(function -> function.contains("purge_idempotency_records"));
        for (String function : definerFunctions) {
            assertThat(hasFunctionPrivilege("mep_readonly", function, "EXECUTE"))
                    .as("mep_readonly EXECUTE %s", function)
                    .isFalse();
            assertThat(hasFunctionPrivilege("mep_app", function, "EXECUTE"))
                    .as("mep_app EXECUTE %s", function)
                    .isTrue();
        }
        JdbcTemplate readonly = MepPostgres.jdbcAs(MepPostgres.READONLY);
        assertThatThrownBy(() -> readonly.queryForObject(
                        "select plt.purge_idempotency_records('1970-01-01T00:00:00Z'::timestamptz, 1)", Integer.class))
                .isInstanceOf(DataAccessException.class)
                .satisfies(denied -> assertThat(SqlStates.of(denied)).isEqualTo("42501"));
    }

    private boolean roleHasPrivilege(String member, String role, String privilege) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("select pg_has_role(?, ?, ?)", Boolean.class, member, role, privilege));
    }

    private boolean hasFunctionPrivilege(String role, String function, String privilege) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select has_function_privilege(?, ?, ?)", Boolean.class, role, function, privilege));
    }

    private boolean hasTablePrivilege(String role, String table, String privilege) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("select has_table_privilege(?, ?, ?)", Boolean.class, role, table, privilege));
    }

    private boolean hasDatabasePrivilege(String role, String database, String privilege) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select has_database_privilege(?, ?, ?)", Boolean.class, role, database, privilege));
    }

    private boolean hasSchemaPrivilege(String role, String schema, String privilege) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("select has_schema_privilege(?, ?, ?)", Boolean.class, role, schema, privilege));
    }
}
