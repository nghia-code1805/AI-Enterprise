package vn.mep.platform.internal.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.mep.platform.kernel.ReportingQueries;
import vn.mep.platform.kernel.ReportingUnavailableException;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TcpRelay;

/**
 * Pool đọc của {@code reporting} cũng qua {@code DatabaseRoleGuard}: cấu hình {@code mep.reporting.datasource.username}
 * nhầm thành role superuser hoặc {@code BYPASSRLS} thì context không khởi động (ADR 0011), như với pool chính. Dựng một
 * context nhỏ chỉ có {@link ReportingDataSourceConfiguration} bằng {@link ApplicationContextRunner}, không thêm context
 * Spring đầy đủ (mỗi context giữ một pool kết nối).
 * <p>
 * Bản sao không với tới thì ngược lại: vẫn khởi động, báo cáo bị từ chối, và chạy lại được mà không cần khởi động lại (ADR 0019, mục "Cập
 * nhật 2026-12-25"). Bản sao tắt rồi bật giả bằng một cổng TCP chuyển tiếp ({@link TcpRelay}).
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

    @Test
    void unreachableReplicaDoesNotStopStartupAndReportsRecoverWithoutARestart() throws Exception {
        int port = TcpRelay.freePort();
        onRelay(port, MepPostgres.READONLY)
                .withPropertyValues("mep.reporting.query.retry-after=0s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ReportingQueries queries = context.getBean(ReportingQueries.class);
                    assertThatThrownBy(() -> tenantSeenBy(queries)).isInstanceOf(ReportingUnavailableException.class);

                    try (TcpRelay relay = TcpRelay.open(port, MepPostgres.jdbcUrl())) {
                        assertThat(tenantSeenBy(queries)).isEqualTo(TENANT_A.toString());
                    }
                    assertThatThrownBy(() -> tenantSeenBy(queries)).isInstanceOf(ReportingUnavailableException.class);
                });
    }

    /** Vừa hỏng thì không thử nối lại ngay: request sau bị từ chối tức thì thay vì chờ hết thời gian nối. */
    @Test
    void afterAFailureTheNextReadsAreRefusedWithoutTryingToConnect() throws Exception {
        int port = TcpRelay.freePort();
        onRelay(port, MepPostgres.READONLY)
                .withPropertyValues("mep.reporting.query.retry-after=10m")
                .run(context -> {
                    ReportingQueries queries = context.getBean(ReportingQueries.class);
                    assertThatThrownBy(() -> tenantSeenBy(queries)).isInstanceOf(ReportingUnavailableException.class);

                    try (TcpRelay relay = TcpRelay.open(port, MepPostgres.jdbcUrl())) {
                        assertThatThrownBy(() -> tenantSeenBy(queries))
                                .isInstanceOf(ReportingUnavailableException.class)
                                .hasNoCause();
                        assertThat(relay.accepted()).isZero();
                    }
                });
    }

    /** Role sai trên bản sao đang tắt lộ ra ở lần nối đầu tiên, trước khi câu truy vấn nào chạy. */
    @Test
    void unsafeRoleFoundLateNeverRunsAQuery() throws Exception {
        int port = TcpRelay.freePort();
        withRole(
                "bypassrls",
                probe -> onRelay(port, probe)
                        .withPropertyValues("mep.reporting.query.retry-after=0s")
                        .run(context -> {
                            assertThat(context).hasNotFailed();
                            ReportingQueries queries = context.getBean(ReportingQueries.class);
                            AtomicBoolean ran = new AtomicBoolean();
                            try (TcpRelay relay = TcpRelay.open(port, MepPostgres.jdbcUrl())) {
                                for (int attempt = 0; attempt < 2; attempt++) {
                                    assertThatThrownBy(() -> asTenant(
                                                    TENANT_A,
                                                    () -> queries.read(jdbc -> {
                                                        ran.set(true);
                                                        return 1;
                                                    })))
                                            .isInstanceOf(ReportingUnavailableException.class);
                                }
                            }
                            assertThat(ran).isFalse();
                        }));
    }

    private ApplicationContextRunner onRelay(int port, String role) {
        return runner.withPropertyValues(
                "mep.reporting.datasource.url=" + TcpRelay.through(port, MepPostgres.jdbcUrl()),
                "mep.reporting.datasource.username=" + role,
                "mep.reporting.datasource.password=" + role);
    }

    private static String tenantSeenBy(ReportingQueries queries) {
        return asTenant(
                        TENANT_A,
                        () -> queries.read(jdbc -> jdbc.sql("select current_setting('app.tenant_id')")
                                .query(String.class)
                                .single()))
                .value();
    }

    /** Tạo role thử nghiệm với thuộc tính {@code attribute}, cấu hình pool đọc dùng nó và chờ context không khởi động. */
    private void assertStartupFailsFor(String attribute, String expectedMessagePart) {
        withRole(
                attribute,
                probe -> runner.withPropertyValues(
                                "mep.reporting.datasource.url=" + MepPostgres.jdbcUrl(),
                                "mep.reporting.datasource.username=" + probe,
                                "mep.reporting.datasource.password=" + probe)
                        .run(context -> {
                            assertThat(context).hasFailed();
                            assertThat(context.getStartupFailure())
                                    .hasStackTraceContaining("'" + probe + "'")
                                    .hasStackTraceContaining("mep-reporting")
                                    .hasStackTraceContaining(expectedMessagePart);
                        }));
    }

    private static void withRole(String attribute, Consumer<String> action) {
        String probe = "reporting_probe_"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        JdbcTemplate admin = MepPostgres.jdbcAsSuperuser();
        try {
            admin.execute("create role " + probe + " login password '" + probe + "' " + attribute);
            String database = admin.queryForObject("select current_database()", String.class);
            admin.execute("grant connect on database \"" + database + "\" to " + probe);
            action.accept(probe);
        } finally {
            admin.execute("drop owned by " + probe);
            admin.execute("drop role " + probe);
        }
    }
}
