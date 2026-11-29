package vn.mep.platform.internal.persistence;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Khai tường minh pool chính của ứng dụng ({@code mep_app}) là {@code @Primary}, để thêm {@code DataSource} của
 * {@code reporting} ({@link ReportingDataSourceConfiguration}) không làm nó biến mất.
 * <p>
 * Lý do: Spring Boot chỉ tự dựng {@code DataSource} khi chưa có bean nào kiểu đó, và chỉ tự dựng {@code JdbcClient} khi
 * chưa có {@code JdbcClient} nào. Có {@code DataSource} hoặc {@code JdbcClient} thứ hai thì phần tự cấu hình lùi lại mà
 * không báo lỗi, và JPA, Flyway, transaction manager, ShedLock, {@code DatabaseRoleGuard} cùng các store JDBC sẽ nhận nhầm
 * pool đọc hoặc không tìm thấy bean. Hai bean này làm đúng như Boot vẫn làm: pool Hikari dựng từ
 * {@code spring.datasource.*} (url, tài khoản) rồi gắn {@code spring.datasource.hikari.*} (cỡ pool, timeout,
 * {@code connection-init-sql}); {@code JdbcClient} dựng từ {@code NamedParameterJdbcTemplate} của Boot như
 * {@code JdbcClientAutoConfiguration}. Không thêm cấu hình nào khác cho pool chính ở đây.
 * <p>
 * Flyway không đi qua bean này: nó kết nối bằng {@code spring.flyway.url/user/password} (role {@code mep_owner}).
 */
@Configuration(proxyBeanMethods = false)
class ApplicationDataSourceConfiguration {

    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource.hikari")
    HikariDataSource dataSource(DataSourceProperties properties) {
        return properties
                .initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();
    }

    @Bean
    @Primary
    JdbcClient jdbcClient(NamedParameterJdbcTemplate namedParameterJdbcTemplate) {
        return JdbcClient.create(namedParameterJdbcTemplate);
    }
}
