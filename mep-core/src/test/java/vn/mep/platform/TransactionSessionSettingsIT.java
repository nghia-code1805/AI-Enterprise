package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.testsupport.MepIntegrationTest;

/**
 * Mỗi transaction đặt {@code lock_timeout}, {@code statement_timeout}, {@code idle_in_transaction_session_timeout} và
 * {@code app.tenant_id} bằng {@code set_config(..., true)} (ADR 0004): chỉ có hiệu lực trong transaction đó. Giá trị
 * mặc định của profile {@code api} (5 giây, 30 giây, 1 phút) lấy từ {@code application.yml}.
 */
@MepIntegrationTest
class TransactionSessionSettingsIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void transactionSetsLockAndStatementTimeouts() {
        String[] settings = asTenant(TENANT_A, () -> tx.execute(status -> timeouts()));

        assertThat(settings).containsExactly("5s", "30s");
    }

    /**
     * Transaction bị bỏ treo (mở rồi không gửi lệnh nào, ví dụ request chờ dịch vụ ngoài) giữ khóa và kết nối của pool:
     * PostgreSQL tự hủy phiên sau {@code idle_in_transaction_session_timeout}, api đặt 1 phút.
     */
    @Test
    void transactionSetsIdleInTransactionTimeout() {
        String idle = asTenant(TENANT_A, () -> tx.execute(status -> show("idle_in_transaction_session_timeout")));

        assertThat(idle).isEqualTo("1min");
    }

    @Test
    void readOnlyTransactionGetsTheSameSettings() {
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);

        String[] settings = asTenant(TENANT_A, () -> readOnly.execute(status -> timeouts()));
        String idle = asTenant(TENANT_A, () -> readOnly.execute(status -> show("idle_in_transaction_session_timeout")));
        String tenant = asTenant(TENANT_A, () -> readOnly.execute(status -> tenantSetting()));

        assertThat(settings).containsExactly("5s", "30s");
        assertThat(idle).isEqualTo("1min");
        assertThat(tenant).isEqualTo(TENANT_A.toString());
    }

    @Test
    void settingsRevertAfterCommit() {
        int transactionBackend = asTenant(
                TENANT_A,
                () -> tx.execute(status -> {
                    assertThat(timeouts()).containsExactly("5s", "30s");
                    return backendPid();
                }));

        // Cùng luồng nên được trả lại đúng connection vừa chạy transaction; đọc cả ba giá trị trong một câu.
        PlainConnectionState after = plainConnectionState();

        assertThat(after.backendPid())
                .as("phải là connection vừa chạy transaction, nếu không test không chứng minh việc dùng lại connection")
                .isEqualTo(transactionBackend);
        // Hết transaction thì trở về giá trị của phiên (connection-init-sql của Hikari, M6), không còn là 0.
        assertThat(after.statementTimeout()).isEqualTo("30s");
        assertThat(after.lockTimeout()).isEqualTo("5s");
        assertThat(after.idleInTransactionTimeout()).isEqualTo("0");
        assertThat(after.tenant()).isEmpty();
    }

    @Test
    void tenantIdComesFromTenantContext() {
        String asA = asTenant(TENANT_A, () -> tx.execute(status -> tenantSetting()));
        BackendAndTenant asB = asTenant(TENANT_B, () -> tx.execute(status -> backendAndTenant()));
        // Transaction không tenant, cùng luồng nên dùng lại connection của tenant B: biến phiên của B không được còn
        // sót. Connection và biến phiên đọc trong một câu để chắc cùng một connection.
        BackendAndTenant withoutTenant = tx.execute(status -> backendAndTenant());

        assertThat(asA).isEqualTo(TENANT_A.toString());
        assertThat(asB.tenant()).isEqualTo(TENANT_B.toString());
        assertThat(withoutTenant.backendPid())
                .as(
                        "phải là connection vừa chạy cho tenant B, nếu không test không chứng minh việc dùng lại connection")
                .isEqualTo(asB.backendPid());
        assertThat(withoutTenant.tenant()).isEmpty();
    }

    private String[] timeouts() {
        return new String[] {show("lock_timeout"), show("statement_timeout")};
    }

    private String tenantSetting() {
        return jdbc.sql("select coalesce(current_setting('app.tenant_id', true), '')")
                .query(String.class)
                .single();
    }

    private String show(String setting) {
        return jdbc.sql("show " + setting).query(String.class).single();
    }

    private int backendPid() {
        return jdbc.sql("select pg_backend_pid()").query(Integer.class).single();
    }

    /** Connection và {@code app.tenant_id} của nó, đọc trong một câu để chắc cùng một connection. */
    private BackendAndTenant backendAndTenant() {
        return jdbc.sql("select pg_backend_pid(), coalesce(current_setting('app.tenant_id', true), '')")
                .query((rs, rowNum) -> new BackendAndTenant(rs.getInt(1), rs.getString(2)))
                .single();
    }

    /** Trạng thái connection đọc ngoài transaction, trong một câu để chắc cùng một connection. */
    private PlainConnectionState plainConnectionState() {
        return jdbc.sql("""
                        select pg_backend_pid(), current_setting('statement_timeout'), current_setting('lock_timeout'),
                               current_setting('idle_in_transaction_session_timeout'),
                               coalesce(current_setting('app.tenant_id', true), '')
                        """)
                .query((rs, rowNum) -> new PlainConnectionState(
                        rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)))
                .single();
    }

    private record BackendAndTenant(int backendPid, String tenant) {}

    private record PlainConnectionState(
            int backendPid,
            String statementTimeout,
            String lockTimeout,
            String idleInTransactionTimeout,
            String tenant) {}
}
