package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Khởi động lõi (profile api) trên PostgreSQL thật và kiểm tra Flyway tạo đủ một schema cho mỗi module.
 * Tự bỏ qua khi máy không có Docker.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class SchemaMigrationTests {

    private static final List<String> MODULE_SCHEMAS =
            List.of("plt", "md", "sal", "pur", "inv", "mfg", "qms", "hr", "acc", "fin", "bi");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void flywayCreatesOneSchemaPerModule() {
        List<String> schemas = jdbc.queryForList(
                "select schema_name from information_schema.schemata", String.class);

        assertThat(schemas).containsAll(MODULE_SCHEMAS);
    }

    @Test
    void flywayHistoryLivesInPlatformSchemaAndEveryModuleHasItsInitMigration() {
        List<String> scripts = jdbc.queryForList(
                "select script from plt.flyway_schema_history where success", String.class);
        Integer failed = jdbc.queryForObject(
                "select count(*) from plt.flyway_schema_history where not success", Integer.class);

        assertThat(failed).isZero();
        for (String schema : MODULE_SCHEMAS) {
            assertThat(scripts).anyMatch(script -> script.endsWith("__" + schema + "_init.sql"));
        }
    }
}
