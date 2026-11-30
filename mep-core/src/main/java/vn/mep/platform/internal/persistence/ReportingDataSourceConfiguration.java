package vn.mep.platform.internal.persistence;

import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Pool kết nối chỉ đọc cho module {@code reporting} ({@code mep_readonly}), tách khỏi pool chính của ứng dụng để báo cáo
 * nặng không tranh kết nối với {@code POST} của người dùng, và để sau này trỏ được sang bản sao đọc
 * ({@code MEP_REPORTING_DB_URL}). Cấu hình ở {@link ReportingDataSourceProperties}.
 * <p>
 * <b>Cách dùng.</b> Module {@code reporting} nhận {@code @Qualifier("reportingJdbcClient") JdbcClient} (hoặc
 * {@code @Qualifier("reportingDataSource") DataSource}). Hai bean này không {@code @Primary}: mọi chỗ nhận {@code DataSource}
 * hay {@code JdbcClient} không kèm {@code @Qualifier} vẫn nhận pool chính ({@link ApplicationDataSourceConfiguration}).
 * Không có transaction manager cho pool này (bean thứ hai làm {@code @Transactional} không {@code @Qualifier} mơ hồ);
 * truy vấn cần tenant tự mở transaction hẹp trên chính {@code DataSource} này.
 * <p>
 * <b>Bẫy RLS.</b> Bảng nghiệp vụ có Row-Level Security theo {@code app.tenant_id}, và biến phiên đó do transaction đặt
 * ({@code TenantSessionJpaDialect}) chỉ cho pool chính. Đọc bằng pool này ngoài transaction, hoặc trong transaction không
 * tự đặt {@code set_config('app.tenant_id', <tenant>, true)}, thấy <b>0 dòng mà không báo lỗi</b> (dễ lầm với "dữ liệu
 * mất"). {@code mep_readonly} vẫn chịu RLS, nên đây là đúng thiết kế: không có tenant thì không có dữ liệu.
 * <p>
 * <b>Bảo vệ role.</b> Pool đọc đi qua {@link DatabaseRoleGuard} như pool chính: cấu hình tài khoản là superuser,
 * {@code BYPASSRLS} hoặc thành viên của role như vậy thì ứng dụng từ chối khởi động. Guard mở một kết nối lúc khởi động
 * nên cấu hình sai bị phát hiện ngay, và bản sao không với tới thì tiến trình cũng không khởi động được (cố ý, để role sai
 * không lọt; chỉ khi tiến trình đang chạy thì bản sao hỏng mới không ảnh hưởng readiness); ngoài việc đó pool tạo lười và
 * {@code minimum-idle} là 0 nên không giữ kết nối khi chưa dùng.
 * <p>
 * Gắn cho cả profile {@code api} lẫn {@code worker}. Giá trị phiên ({@code statement_timeout}, {@code lock_timeout}) lấy từ
 * cùng {@code spring.datasource.hikari.connection-init-sql} của pool chính.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ReportingDataSourceProperties.class)
class ReportingDataSourceConfiguration {

    /** Giống pool chính: chờ kết nối quá 5 giây thì thôi thay vì treo tới 30 giây. */
    private static final Duration CONNECTION_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    HikariDataSource reportingDataSource(
            ReportingDataSourceProperties properties,
            @Value("${spring.datasource.hikari.connection-init-sql:}") String connectionInitSql) {
        // Dựng bằng setter chứ không bằng HikariConfig: HikariDataSource(config) mở pool ngay, còn ở đây pool chỉ mở
        // khi có kết nối đầu tiên.
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setPoolName("mep-reporting");
        dataSource.setJdbcUrl(properties.url());
        dataSource.setUsername(properties.username());
        dataSource.setPassword(properties.password());
        dataSource.setMaximumPoolSize(properties.maximumPoolSize());
        dataSource.setMinimumIdle(0);
        dataSource.setReadOnly(true);
        dataSource.setConnectionTimeout(CONNECTION_TIMEOUT.toMillis());
        if (!connectionInitSql.isBlank()) {
            dataSource.setConnectionInitSql(connectionInitSql);
        }
        return dataSource;
    }

    @Bean
    JdbcClient reportingJdbcClient(@Qualifier("reportingDataSource") DataSource reportingDataSource) {
        return JdbcClient.create(reportingDataSource);
    }

    /** Guard thứ hai, cho pool đọc: bản {@code @Component} của {@link DatabaseRoleGuard} chỉ kiểm pool chính. */
    @Bean
    DatabaseRoleGuard reportingDatabaseRoleGuard(@Qualifier("reportingJdbcClient") JdbcClient reportingJdbcClient) {
        return new DatabaseRoleGuard(reportingJdbcClient);
    }
}
