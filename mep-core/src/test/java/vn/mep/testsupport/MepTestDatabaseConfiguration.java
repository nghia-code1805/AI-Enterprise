package vn.mep.testsupport;

import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.api.Location;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * Cấu hình dùng chung cho test tích hợp, nạp bởi {@link MepIntegrationTest}: trỏ ứng dụng vào PostgreSQL của
 * {@link MepPostgres} với đúng cặp role như môi trường thật (ứng dụng {@code mep_app}, Flyway {@code mep_owner}),
 * và nạp thêm migration chỉ dùng cho test (schema {@code tst}).
 */
@TestConfiguration(proxyBeanMethods = false)
public class MepTestDatabaseConfiguration {

    /** Thư mục migration của test (schema {@code tst}); không nằm trong JAR chạy thật. */
    static final String TEST_MIGRATION_LOCATION = "classpath:db/testmigration";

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

    /** Nối thư mục migration của test vào danh sách {@code spring.flyway.locations} sẵn có, không thay thế. */
    @Bean
    FlywayConfigurationCustomizer testMigrationLocation() {
        return configuration -> {
            List<String> locations = new ArrayList<>();
            for (Location location : configuration.getLocations()) {
                locations.add(location.getDescriptor());
            }
            locations.add(TEST_MIGRATION_LOCATION);
            configuration.locations(locations.toArray(String[]::new));
        };
    }
}
