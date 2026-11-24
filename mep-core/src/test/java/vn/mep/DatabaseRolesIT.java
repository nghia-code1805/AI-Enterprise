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
            assertThat(hasSchemaPrivilege("mep_app", schema, "USAGE"))
                    .as("mep_app USAGE %s", schema)
                    .isTrue();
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
     * Chiều ngược lại: role {@code keycloak} kết nối được database {@code mep} (PUBLIC có CONNECT mặc định) nhưng
     * không dùng được schema nghiệp vụ nào, nên không đọc được bảng nào của MEP.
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
