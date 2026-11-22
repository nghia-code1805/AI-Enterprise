package vn.mep.testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * Cấu hình dùng chung cho test tích hợp, nạp bởi {@link MepIntegrationTest}: trỏ ứng dụng vào PostgreSQL của
 * {@link MepPostgres} với đúng cặp role như môi trường thật (ứng dụng {@code mep_app}, Flyway {@code mep_owner}).
 */
@TestConfiguration(proxyBeanMethods = false)
public class MepTestDatabaseConfiguration {

    @Bean
    DynamicPropertyRegistrar mepDatabaseProperties() {
        return registry -> {
            registry.add("spring.datasource.url", MepPostgres::jdbcUrl);
            registry.add("spring.datasource.username", () -> MepPostgres.APP);
            registry.add("spring.datasource.password", () -> MepPostgres.APP);
            registry.add("spring.flyway.user", () -> MepPostgres.OWNER);
            registry.add("spring.flyway.password", () -> MepPostgres.OWNER);
        };
    }
}
