package vn.mep.platform.internal.persistence;

import com.github.benmanes.caffeine.cache.Ticker;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.kernel.ReportingQueries;

/**
 * Pool kết nối chỉ đọc cho module {@code reporting} ({@code mep_readonly}), tách khỏi pool chính của ứng dụng để báo cáo
 * nặng không tranh kết nối với {@code POST} của người dùng, và để sau này trỏ được sang bản sao đọc
 * ({@code MEP_REPORTING_DB_URL}). Cấu hình ở {@link ReportingDataSourceProperties}.
 * <p>
 * <b>Cách dùng.</b> Module {@code reporting} chỉ đọc qua {@link ReportingQueries}: cổng này mở transaction chỉ đọc và đặt tenant. Các
 * bean {@code DataSource} và {@code JdbcClient} ở đây không {@code @Primary}: mọi chỗ nhận chúng không kèm {@code @Qualifier} vẫn nhận
 * pool chính ({@link ApplicationDataSourceConfiguration}). Không có bean transaction manager cho pool này (bean thứ hai làm
 * {@code @Transactional} không {@code @Qualifier} mơ hồ).
 * <p>
 * <b>Bẫy RLS.</b> Biến phiên {@code app.tenant_id} do {@code TenantSessionJpaDialect} đặt chỉ cho pool chính. Dùng thẳng
 * {@code reportingJdbcClient} mà không tự đặt tenant thì thấy <b>0 dòng mà không báo lỗi</b>.
 * <p>
 * <b>Bảo vệ role.</b> {@link ReportingRoleGuard} kiểm role lúc khởi động: nối được mà role là superuser, {@code BYPASSRLS} hoặc thành viên
 * của role như vậy thì từ chối khởi động; không nối được thì chỉ cảnh báo, kiểm lại ở lần đọc đầu tiên (ADR 0019, mục "Cập nhật
 * 2026-12-25"). Ngoài việc đó pool tạo lười và {@code minimum-idle} là 0 nên không giữ kết nối khi chưa dùng.
 * <p>
 * Gắn cho cả profile {@code api} lẫn {@code worker}. Giá trị phiên ({@code statement_timeout}, {@code lock_timeout}) lấy từ
 * cùng {@code spring.datasource.hikari.connection-init-sql} của pool chính; {@link ReportingQueries} đặt thời gian tối đa ngắn hơn cho
 * từng lần đọc.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ReportingDataSourceProperties.class, ReportingQueryProperties.class})
class ReportingDataSourceConfiguration {

    /** Tên pool ở metric và log. */
    static final String POOL_NAME = "mep-reporting";

    /** Kết nối bị giữ lâu hơn mức này là rò: câu lệnh báo cáo chỉ được chạy 15 giây. */
    private static final Duration LEAK_DETECTION = Duration.ofSeconds(60);

    /** Giống pool chính: chờ kết nối quá 5 giây thì thôi thay vì treo tới 30 giây. */
    private static final Duration CONNECTION_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    HikariDataSource reportingDataSource(
            ReportingDataSourceProperties properties,
            @Value("${spring.datasource.hikari.connection-init-sql:}") String connectionInitSql) {
        // Dựng bằng setter chứ không bằng HikariConfig: HikariDataSource(config) mở pool ngay, còn ở đây pool chỉ mở
        // khi có kết nối đầu tiên.
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setPoolName(POOL_NAME);
        dataSource.setJdbcUrl(properties.url());
        dataSource.setUsername(properties.username());
        dataSource.setPassword(properties.password());
        dataSource.setMaximumPoolSize(properties.maximumPoolSize());
        dataSource.setMinimumIdle(0);
        dataSource.setReadOnly(true);
        dataSource.setConnectionTimeout(CONNECTION_TIMEOUT.toMillis());
        // Thời gian chờ mở socket của driver (giây): không có thì luồng dựng kết nối của pool còn treo sau khi pool đã
        // thôi chờ.
        dataSource.addDataSourceProperty("connectTimeout", String.valueOf(CONNECTION_TIMEOUT.toSeconds()));
        // Không nối được lúc mở pool lần đầu thì để getConnection báo lỗi SQL như mọi lần sau, không ném lỗi riêng của
        // Hikari.
        dataSource.setInitializationFailTimeout(-1);
        dataSource.setLeakDetectionThreshold(LEAK_DETECTION.toMillis());
        if (!connectionInitSql.isBlank()) {
            dataSource.setConnectionInitSql(connectionInitSql);
        }
        return dataSource;
    }

    @Bean
    JdbcClient reportingJdbcClient(@Qualifier("reportingDataSource") DataSource reportingDataSource) {
        return JdbcClient.create(reportingDataSource);
    }

    /** Guard của pool đọc: bản {@code @Component} của {@link DatabaseRoleGuard} chỉ kiểm pool chính. */
    @Bean
    ReportingRoleGuard reportingRoleGuard(@Qualifier("reportingJdbcClient") JdbcClient reportingJdbcClient) {
        return new ReportingRoleGuard(reportingJdbcClient);
    }

    @Bean
    ReportingQueries reportingQueries(
            @Qualifier("reportingDataSource") DataSource reportingDataSource,
            @Qualifier("reportingJdbcClient") JdbcClient reportingJdbcClient,
            ReportingRoleGuard reportingRoleGuard,
            ReportingQueryProperties properties) {
        return new DefaultReportingQueries(
                reportingDataSource, reportingJdbcClient, reportingRoleGuard, properties, Ticker.systemTicker());
    }
}
