package vn.mep.platform.internal.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;

/**
 * Lõi từ chối khởi động khi role database bỏ qua được Row-Level Security (ADR 0011). Test chạy guard trên hai kết
 * nối: kết nối của ứng dụng ({@code mep_app}, phải qua) và superuser của container Testcontainers (phải bị từ chối).
 */
@MepIntegrationTest
class DatabaseRoleGuardIT {

    @Autowired
    JdbcClient applicationJdbc;

    @Autowired
    ApplicationContext context;

    @Test
    void guardAcceptsApplicationRole() {
        DatabaseRoleGuard guard = new DatabaseRoleGuard(applicationJdbc);

        assertThatCode(guard::verify).doesNotThrowAnyException();
    }

    @Test
    void guardRejectsSuperuser() {
        DatabaseRoleGuard guard = new DatabaseRoleGuard(JdbcClient.create(MepPostgres.jdbcAsSuperuser()));

        assertThatIllegalStateException()
                .isThrownBy(guard::verify)
                .withMessageContaining("'test'")
                .withMessageContaining("BYPASSRLS");
    }

    @Test
    void startupHookRunsTheCheck() {
        DatabaseRoleGuard guard = new DatabaseRoleGuard(JdbcClient.create(MepPostgres.jdbcAsSuperuser()));

        assertThatIllegalStateException().isThrownBy(guard::afterSingletonsInstantiated);
    }

    @Test
    void guardIsRegisteredAsStartupCheckOfTheApplication() {
        assertThat(context.getBeansOfType(DatabaseRoleGuard.class).values())
                .singleElement()
                .isInstanceOf(SmartInitializingSingleton.class);
    }
}
