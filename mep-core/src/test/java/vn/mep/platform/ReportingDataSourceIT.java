package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.runAsTenant;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.SqlStates;

/**
 * DataSource chỉ đọc cho module {@code reporting} (M6): pool riêng kết nối bằng {@code mep_readonly}, cạnh pool chính của
 * ứng dụng ({@code mep_app}). Spring Boot lùi {@code DataSourceAutoConfiguration} khi có một {@code DataSource} khác nên
 * thêm pool đọc có thể âm thầm thay pool chính; các ca đầu ghim rằng pool chính vẫn là bean {@code @Primary} bound từ
 * {@code spring.datasource.*} và mọi nơi dùng nó (JPA, Flyway, {@code JdbcClient}, bộ bảo vệ role) vẫn thấy đúng nó.
 * <p>
 * Ca "role superuser/{@code BYPASSRLS} bị từ chối lúc khởi động" ở {@code ReportingDataSourceGuardIT} (dựng context nhỏ,
 * không thêm context Spring đầy đủ).
 */
@MepIntegrationTest
class ReportingDataSourceIT {

    /** Mã SQLState {@code insufficient_privilege}: thiếu quyền trên bảng (không phải vi phạm policy RLS). */
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    @Autowired
    ConfigurableApplicationContext context;

    @Autowired
    DataSource dataSource;

    @Autowired
    @Qualifier("reportingDataSource")
    DataSource reportingDataSource;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    @Qualifier("reportingJdbcClient")
    JdbcClient reportingJdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    Flyway flyway;

    @Test
    void exactlyOneDataSourceIsPrimaryAndItIsTheApplicationPool() {
        String[] names = context.getBeanNamesForType(DataSource.class);
        long primaries = java.util.Arrays.stream(names)
                .filter(name -> context.getBeanFactory().getBeanDefinition(name).isPrimary())
                .count();

        assertThat(names).containsExactlyInAnyOrder("dataSource", "reportingDataSource");
        assertThat(primaries).isEqualTo(1);
        assertThat(context.getBeanFactory().getBeanDefinition("dataSource").isPrimary())
                .isTrue();
        assertThat(context.getBean(DataSource.class)).isSameAs(dataSource);
        assertThat(currentUser(jdbc)).isEqualTo("mep_app");
    }

    @Test
    void reportingPoolConnectsAsReadonlyRoleAndIsNotTheApplicationPool() {
        assertThat(reportingDataSource).isNotSameAs(dataSource);
        assertThat(currentUser(reportingJdbc)).isEqualTo("mep_readonly");
    }

    @Test
    void reportingPoolIsSmallLazyAndReadOnly() throws SQLException {
        HikariDataSource hikari = reportingDataSource.unwrap(HikariDataSource.class);

        assertThat(hikari.getMaximumPoolSize()).isEqualTo(5);
        assertThat(hikari.getMinimumIdle()).isZero();
        assertThat(hikari.isReadOnly()).isTrue();
        assertThat(hikari.getConnectionInitSql())
                .as("cùng giá trị phiên (statement_timeout, lock_timeout) với pool chính")
                .isEqualTo(dataSource.unwrap(HikariDataSource.class).getConnectionInitSql())
                .contains("statement_timeout");
        assertThat(reportingJdbc
                        .sql("select current_setting('statement_timeout')")
                        .query(String.class)
                        .single())
                .isEqualTo("30s");
    }

    @Test
    void jpaTransactionManagerFlywayAndRoleGuardsStillUseTheApplicationSetup() {
        assertThat(transactionManager).isInstanceOf(JpaTransactionManager.class);
        assertThat(((JpaTransactionManager) transactionManager).getDataSource())
                .as("JPA phải dùng pool chính, không phải pool đọc")
                .isSameAs(dataSource);
        assertThat(flyway.info().applied()).isNotEmpty();
        // Hai bộ bảo vệ role (lớp riêng tư của gói persistence nên tìm theo tên lớp): cứng cho pool chính, mềm cho pool
        // đọc.
        assertThat(java.util.Arrays.stream(context.getBeanDefinitionNames())
                        .map(context::getType)
                        .filter(java.util.Objects::nonNull)
                        .map(Class::getSimpleName)
                        .filter(name -> name.endsWith("RoleGuard")))
                .containsExactlyInAnyOrder("DatabaseRoleGuard", "ReportingRoleGuard");
    }

    @Test
    void insertIsDeniedForTheReportingRole() {
        Throwable thrown = catchThrowable(() -> reportingJdbc
                .sql("insert into plt.job_run (id, job_name, instance_id, started_at, status)"
                        + " values (:id, 'reporting-probe', 'test', now(), 'RUNNING')")
                .param("id", UUID.randomUUID())
                .update());

        assertThat(thrown).isNotNull();
        assertThat(SqlStates.of(thrown)).isEqualTo(INSUFFICIENT_PRIVILEGE);
    }

    /**
     * Bẫy "không có tenant" của mọi truy cập database: ngoài transaction có {@code app.tenant_id} bảng có RLS thấy 0 dòng
     * (không báo lỗi); trong transaction tự đặt {@code set_config('app.tenant_id', ..., true)} thì thấy đúng dòng của tenant đó.
     */
    @Test
    void rlsTablesAreInvisibleWithoutTenantAndIsolatedPerTenantInsideTransaction() {
        UUID idA = UUID.randomUUID();
        UUID idB = UUID.randomUUID();
        runAsTenant(TENANT_A, () -> tx.executeWithoutResult(status -> insertDocument(idA, TENANT_A)));
        runAsTenant(TENANT_B, () -> tx.executeWithoutResult(status -> insertDocument(idB, TENANT_B)));
        TransactionTemplate reportingTx =
                new TransactionTemplate(new DataSourceTransactionManager(reportingDataSource));

        long withoutTenant = countBoth(idA, idB);
        long[] asTenantA = reportingTx.execute(status -> {
            setTenant(TENANT_A);
            return new long[] {count(idA), count(idB)};
        });
        long[] asTenantB = reportingTx.execute(status -> {
            setTenant(TENANT_B);
            return new long[] {count(idA), count(idB)};
        });

        assertThat(withoutTenant).isZero();
        assertThat(asTenantA).containsExactly(1, 0);
        assertThat(asTenantB).containsExactly(0, 1);
    }

    private void insertDocument(UUID id, UUID tenantId) {
        jdbc.sql(
                        "insert into tst.sample_document (id, tenant_id, code, amount, status, version, created_at, created_by,"
                                + " updated_at, updated_by) values (:id, :tenant, :code, 1000, 'DRAFT', 0, now(), :user, now(), :user)")
                .param("id", id)
                .param("tenant", tenantId)
                .param("code", "R-" + id.toString().substring(0, 8))
                .param("user", UUID.randomUUID())
                .update();
    }

    private void setTenant(UUID tenantId) {
        reportingJdbc
                .sql("select set_config('app.tenant_id', :tenant, true)")
                .param("tenant", tenantId.toString())
                .query(String.class)
                .single();
    }

    private long countBoth(UUID idA, UUID idB) {
        return reportingJdbc
                .sql("select count(*) from tst.sample_document where id in (:a, :b)")
                .param("a", idA)
                .param("b", idB)
                .query(Long.class)
                .single();
    }

    private long count(UUID id) {
        return reportingJdbc
                .sql("select count(*) from tst.sample_document where id = :id")
                .param("id", id)
                .query(Long.class)
                .single();
    }

    private static String currentUser(JdbcClient client) {
        return client.sql("select current_user").query(String.class).single();
    }
}
