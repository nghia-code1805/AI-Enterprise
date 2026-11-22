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
 * Mỗi transaction đặt {@code lock_timeout}, {@code statement_timeout} và {@code app.tenant_id} bằng
 * {@code set_config(..., true)} (ADR 0004): chỉ có hiệu lực trong transaction đó. Giá trị mặc định của profile
 * {@code api} (5 giây, 30 giây) lấy từ {@code application.yml}.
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

    @Test
    void readOnlyTransactionGetsTheSameSettings() {
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);

        String[] settings = asTenant(TENANT_A, () -> readOnly.execute(status -> timeouts()));
        String tenant = asTenant(TENANT_A, () -> readOnly.execute(status -> tenantSetting()));

        assertThat(settings).containsExactly("5s", "30s");
        assertThat(tenant).isEqualTo(TENANT_A.toString());
    }

    @Test
    void settingsRevertAfterCommit() {
        asTenant(TENANT_A, () -> tx.execute(status -> timeouts()));

        assertThat(show("statement_timeout")).isEqualTo("0");
        assertThat(show("lock_timeout")).isEqualTo("0");
    }

    @Test
    void tenantIdComesFromTenantContext() {
        String asA = asTenant(TENANT_A, () -> tx.execute(status -> tenantSetting()));
        String asB = asTenant(TENANT_B, () -> tx.execute(status -> tenantSetting()));
        String withoutTenant = tx.execute(status -> tenantSetting());

        assertThat(asA).isEqualTo(TENANT_A.toString());
        assertThat(asB).isEqualTo(TENANT_B.toString());
        assertThat(withoutTenant).isEmpty();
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
}
