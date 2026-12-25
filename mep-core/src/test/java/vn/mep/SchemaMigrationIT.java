package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mep.testsupport.MepSchemas.MODULE_SCHEMAS;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;

/**
 * Khởi động lõi (profile api) trên PostgreSQL thật và kiểm tra Flyway tạo đủ một schema cho mỗi module.
 * Tự bỏ qua khi máy không có Docker.
 */
@MepIntegrationTest
class SchemaMigrationIT {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void flywayCreatesOneSchemaPerModule() {
        // Không đọc information_schema.schemata: nó ẩn schema mà role đang nối không có quyền, và mep_app không có
        // quyền
        // ở bi (ADR 0060).
        List<String> schemas = jdbc.queryForList("select nspname from pg_namespace", String.class);

        assertThat(schemas).containsAll(MODULE_SCHEMAS);
    }

    @Test
    void flywayHistoryLivesInPlatformSchemaAndEveryModuleHasItsInitMigration() {
        // mep_app không có quyền trên bảng lịch sử Flyway: Flyway tạo bảng này trước migration đầu tiên, còn quyền mặc
        // định của schema plt (V202611221301__plt_grants.sql) chỉ áp cho bảng tạo sau nó, nên đọc bằng chủ schema.
        var owner = MepPostgres.jdbcAs(MepPostgres.OWNER);
        List<String> scripts =
                owner.queryForList("select script from plt.flyway_schema_history where success", String.class);
        Integer failed =
                owner.queryForObject("select count(*) from plt.flyway_schema_history where not success", Integer.class);

        assertThat(failed).isZero();
        for (String schema : MODULE_SCHEMAS) {
            assertThat(scripts).anyMatch(script -> script.endsWith("__" + schema + "_init.sql"));
        }
    }
}
