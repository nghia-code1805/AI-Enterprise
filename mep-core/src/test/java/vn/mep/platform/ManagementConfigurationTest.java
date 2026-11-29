package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.Environment;

/**
 * Cấu hình vận hành thật của lõi (M6), đọc từ {@code application*.yml}, không cần Docker: cổng quản lý riêng cho từng vai trò, nhãn
 * số liệu {@code application}/{@code role} (Prometheus phân biệt api và worker nhờ nhãn này), tên pool chính, chỉ ba endpoint actuator
 * được mở, tắt êm. Chạy không chỉ định profile thì dùng profile mặc định {@code api}, nên bản chạy trơn cũng có {@code role=api}.
 */
class ManagementConfigurationTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer());

    @Test
    void apiRoleIsTheDefaultAndHasItsOwnManagementPort() {
        runner.run(context -> {
            Environment env = context.getEnvironment();
            assertThat(env.getActiveProfiles()).isEmpty();
            assertThat(env.getProperty("management.server.port", Integer.class)).isEqualTo(8182);
            assertThat(env.getProperty("server.port", Integer.class)).isEqualTo(8180);
            assertThat(env.getProperty("management.metrics.tags.application")).isEqualTo("mep-core");
            assertThat(env.getProperty("management.metrics.tags.role")).isEqualTo("api");
            assertCommon(env);
        });
    }

    @Test
    void workerRoleHasItsOwnManagementPortAndRoleTag() {
        runner.withPropertyValues("spring.profiles.active=worker").run(context -> {
            Environment env = context.getEnvironment();
            assertThat(env.getProperty("management.server.port", Integer.class)).isEqualTo(8183);
            assertThat(env.getProperty("server.port", Integer.class)).isEqualTo(8181);
            assertThat(env.getProperty("management.metrics.tags.application")).isEqualTo("mep-core");
            assertThat(env.getProperty("management.metrics.tags.role")).isEqualTo("worker");
            assertThat(env.getProperty("spring.task.scheduling.shutdown.await-termination-period"))
                    .isEqualTo("30s");
            assertCommon(env);
        });
    }

    private static void assertCommon(Environment env) {
        assertThat(env.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health,info,prometheus");
        assertThat(env.getProperty("spring.datasource.hikari.pool-name")).isEqualTo("mep-app");
        assertThat(env.getProperty("server.shutdown")).isEqualTo("graceful");
        assertThat(env.getProperty("spring.lifecycle.timeout-per-shutdown-phase"))
                .isEqualTo("30s");
        // Hai ID tenant/người dùng không bao giờ là nhãn số liệu: chỉ hai nhãn tĩnh ở trên.
        assertThat(env.getProperty("management.metrics.tags.tenantId")).isNull();
        assertThat(env.getProperty("management.metrics.tags.userId")).isNull();
    }
}
