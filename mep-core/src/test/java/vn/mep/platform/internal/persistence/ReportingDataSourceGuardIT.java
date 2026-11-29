package vn.mep.platform.internal.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.mep.testsupport.MepPostgres;

/**
 * Pool đọc của {@code reporting} cũng qua {@code DatabaseRoleGuard}: cấu hình {@code mep.reporting.datasource.username}
 * nhầm thành role superuser hoặc {@code BYPASSRLS} thì context không khởi động (ADR 0011), như với pool chính. Dựng một
 * context nhỏ chỉ có {@link ReportingDataSourceConfiguration} bằng {@link ApplicationContextRunner}, không thêm context
 * Spring đầy đủ (mỗi context giữ một pool kết nối).
 */
@Testcontainers(disabledWithoutDocker = true)
class ReportingDataSourceGuardIT {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(ReportingDataSourceConfiguration.class);

    @Test
    void contextStartsWithTheReadonlyRole() {
        runner.withPropertyValues(
                        "mep.reporting.datasource.url=" + MepPostgres.jdbcUrl(),
                        "mep.reporting.datasource.username=" + MepPostgres.READONLY,
                        "mep.reporting.datasource.password=" + MepPostgres.READONLY)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean("reportingJdbcClient", JdbcClient.class)
                                    .sql("select current_user")
                                    .query(String.class)
                                    .single())
                            .isEqualTo(MepPostgres.READONLY);
                });
    }

    @Test
    void contextFailsWhenReportingRoleBypassesRls() {
        assertStartupFailsFor("bypassrls", "BYPASSRLS");
    }

    @Test
    void contextFailsWhenReportingRoleIsSuperuser() {
        assertStartupFailsFor("superuser", "superuser");
    }

    /** Tạo role thử nghiệm với thuộc tính {@code attribute}, cấu hình pool đọc dùng nó và chờ context không khởi động. */
    private void assertStartupFailsFor(String attribute, String expectedMessagePart) {
        String probe = "reporting_probe_"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        JdbcTemplate admin = MepPostgres.jdbcAsSuperuser();
        try {
            admin.execute("create role " + probe + " login password '" + probe + "' " + attribute);
            String database = admin.queryForObject("select current_database()", String.class);
            admin.execute("grant connect on database \"" + database + "\" to " + probe);

            runner.withPropertyValues(
                            "mep.reporting.datasource.url=" + MepPostgres.jdbcUrl(),
                            "mep.reporting.datasource.username=" + probe,
                            "mep.reporting.datasource.password=" + probe)
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(context.getStartupFailure())
                                .hasStackTraceContaining("'" + probe + "'")
                                .hasStackTraceContaining(expectedMessagePart);
                    });
        } finally {
            admin.execute("drop owned by " + probe);
            admin.execute("drop role " + probe);
        }
    }
}
