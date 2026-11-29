package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;

/**
 * Giá trị mặc định của phiên database (M6): {@code statement_timeout} 30 giây và {@code lock_timeout} 5 giây đặt bằng
 * {@code connection-init-sql} của Hikari, để câu lệnh chạy ngoài transaction ({@code plt.claim_outbox_events},
 * {@code plt.outbox_stats}, lấy và nhả khóa ShedLock) cũng có giới hạn. Trước đó chỉ transaction mới có timeout (do
 * {@code TenantSessionJpaDialect} đặt bằng {@code set_config(..., true)}), còn câu autocommit chạy không giới hạn.
 * <p>
 * Giá trị đặt ở Hikari mà không ở JDBC URL: {@code spring.flyway.url} dùng lại URL của ứng dụng, và migration không được
 * bị cắt ở 30 giây. Chạy trên {@link MepWorkerIntegrationTest} (cả hai profile {@code api} và {@code worker}) để chứng minh
 * profile worker nới timeout của transaction mà không đụng giá trị của phiên.
 * <p>
 * Không có ca "{@code pg_sleep} vượt giới hạn thì bị hủy {@code 57014}": chỉnh {@code mep.db.session-statement-timeout}
 * xuống vài giây phải qua {@code @TestPropertySource}, tức thêm một context Spring (mỗi context giữ một pool kết nối).
 * Việc PostgreSQL hủy câu lệnh quá giờ là hành vi của PostgreSQL; ở đây khóa lại là giá trị phiên đúng như cấu hình.
 */
@MepWorkerIntegrationTest
class SessionDefaultsIT {

    @Autowired
    DataSource dataSource;

    @Autowired
    Environment environment;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    void connectionOutsideTransactionHasSessionDefaults() throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement();
                ResultSet rs = statement.executeQuery(
                        "select current_setting('statement_timeout'), current_setting('lock_timeout')")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString(1)).isEqualTo("30s");
            assertThat(rs.getString(2)).isEqualTo("5s");
        }
    }

    /** Hikari cấp lại cùng một kết nối cho mọi lần mượn; giá trị phiên không phải chỉ có ở kết nối đầu tiên. */
    @Test
    void everyConnectionOfThePoolHasSessionDefaults() throws SQLException {
        for (int i = 0; i < 5; i++) {
            try (Connection connection = dataSource.getConnection();
                    Statement statement = connection.createStatement();
                    ResultSet rs = statement.executeQuery("show statement_timeout")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("30s");
            }
        }
    }

    /**
     * Trong transaction, {@code set_config(..., true)} của {@code TenantSessionJpaDialect} đè lên giá trị phiên: context này
     * chạy cả profile worker nên giá trị transaction là 10 giây và 5 phút (nới cho job dài), khác 5 giây và 30 giây của
     * phiên. Hết transaction thì giá trị phiên trở lại.
     */
    @Test
    void transactionValuesOverrideTheSessionOnesAndRevertAfterwards() {
        String[] inTransaction = asTenant(TENANT_A, () -> tx.execute(status -> timeouts()));

        assertThat(inTransaction).containsExactly("10s", "5min");
        assertThat(environment.getProperty("mep.db.lock-timeout")).isEqualTo("10s");
        assertThat(environment.getProperty("mep.db.statement-timeout")).isEqualTo("5m");

        String[] outside = timeouts();
        assertThat(outside).containsExactly("5s", "30s");
    }

    /** Profile worker không đặt lại khóa của phiên: câu ngoài transaction của worker đều ngắn, giữ 30 giây và 5 giây. */
    @Test
    void workerProfileKeepsTheSessionKeys() {
        assertThat(environment.getProperty("mep.db.session-statement-timeout")).isEqualTo("30s");
        assertThat(environment.getProperty("mep.db.session-lock-timeout")).isEqualTo("5s");
    }

    /** Flyway dùng lại URL của ứng dụng: URL không chứa timeout và kết nối không qua Hikari không bị giới hạn. */
    @Test
    void flywayIsNotCappedBySessionDefaults() {
        assertThat(environment.getProperty("spring.flyway.url")).isNotBlank().doesNotContain("statement_timeout");
        assertThat(environment.getProperty("spring.datasource.url")).doesNotContain("statement_timeout");

        String statementTimeout = MepPostgres.jdbcAs(MepPostgres.OWNER)
                .queryForObject("select current_setting('statement_timeout')", String.class);
        assertThat(statementTimeout).isEqualTo("0");
    }

    private String[] timeouts() {
        return new String[] {
            jdbc.sql("show lock_timeout").query(String.class).single(),
            jdbc.sql("show statement_timeout").query(String.class).single()
        };
    }
}
