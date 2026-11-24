package vn.mep.platform.internal.job;

import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Khóa job theo lịch giữa nhiều bản core-worker bằng ShedLock (ADR 0017): job gắn {@code @SchedulerLock} chỉ chạy ở một
 * bản tại một thời điểm, bản khác bỏ qua lần đó. Khóa nằm ở bảng {@code plt.shedlock} (chung mọi tenant, không RLS).
 * <p>
 * {@code usingDbTime()}: hạn khóa tính theo giờ database, không theo đồng hồ từng máy, nên máy lệch giờ không làm hai
 * bản cùng giữ khóa (ngoại lệ có chủ ý của quy tắc "giờ lấy từ bean Clock"). {@code lockAtMostFor} mặc định 10 phút: bản
 * worker chết giữa chừng thì sau chừng đó bản khác chạy được job; job nào chạy lâu hơn khai {@code lockAtMostFor} riêng.
 * <p>
 * Hai cột {@code lock_until}, {@code locked_at} của {@code plt.shedlock} là {@code timestamp} (không múi giờ) và ShedLock
 * ghi vào đó {@code timezone('utc', CURRENT_TIMESTAMP)}, tức giờ UTC: mọi phép so sánh là {@code timestamp} với
 * {@code timestamp} nên không phụ thuộc múi giờ của phiên (driver JDBC đặt bằng múi giờ mặc định của JVM) và các bản
 * worker không cần cùng múi giờ JVM. Đổi hai cột sang {@code timestamptz} sẽ làm giá trị ghi bị hiểu theo múi giờ phiên
 * lúc ghi và so theo múi giờ phiên lúc đọc, lệch hàng giờ khi hai bản worker khác múi giờ ({@code WorkerProfileIT} giữ
 * điều này).
 */
@Configuration(proxyBeanMethods = false)
@Profile("worker")
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
class SchedulerLockConfiguration {

    @Bean
    LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .withTableName("plt.shedlock")
                .usingDbTime()
                .build());
    }
}
