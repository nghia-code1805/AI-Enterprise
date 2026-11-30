package vn.mep.testsupport.perf;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import vn.mep.testsupport.MepTestDatabaseConfiguration;
import vn.mep.testsupport.sample.SampleVoucherApprovedHandler;
import vn.mep.testsupport.sample.SampleVoucherController;
import vn.mep.testsupport.sample.SampleVoucherService;

/**
 * Phần của {@code src/test} mà ứng dụng đo tải ({@link PerfApplication}) đưa vào lõi: chứng từ mẫu ({@code SampleVoucherService},
 * {@code SampleVoucherController} ở {@code /api/test/vouchers}), handler outbox ghi sổ chứng từ đã duyệt (chạy ở profile worker, cùng
 * JVM), bộ cấp số {@link PerfNumberAllocator} và thư mục migration test (schema {@code tst}). Không kéo {@code MutableClock}, bộ đếm SQL
 * hay Testcontainers của {@link MepTestDatabaseConfiguration}: ứng dụng đo tải dùng đồng hồ thật và kết nối PostgreSQL theo cấu hình
 * ({@code MEP_DB_URL}), nên cấu hình test kia (cố ý) không được {@code @Import}.
 * <p>
 * <b>Phải là {@code @TestConfiguration}</b> (không phải {@code @Configuration}): ở mọi test tích hợp, {@code @SpringBootApplication} quét
 * {@code vn.mep} và chỉ {@code @TestConfiguration}/{@code @TestComponent} được bộ lọc của test bỏ qua. Là {@code @Configuration} thì lớp này
 * lọt vào mọi context test, thêm bộ cấp số thứ hai cạnh {@code SampleVoucherNumberAllocator} và làm mọi test duyệt chứng từ hỏng
 * ({@code NoUniqueBeanDefinitionException}). Ứng dụng đo tải nạp nó tường minh (nguồn của {@link PerfApplication#builder()}), không nhờ quét.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import({SampleVoucherService.class, SampleVoucherController.class, SampleVoucherApprovedHandler.class})
class PerfConfiguration {

    @Bean
    PerfNumberAllocator perfNumberAllocator() {
        return new PerfNumberAllocator();
    }

    /** Nối thư mục migration của test vào {@code spring.flyway.locations} (dùng lại cách của test tích hợp, không thay thế). */
    @Bean
    FlywayConfigurationCustomizer perfTestMigrationLocation() {
        return MepTestDatabaseConfiguration::addTestMigrationLocation;
    }

    /**
     * Ghi một dòng log khi ứng dụng sẵn sàng với các tham số ảnh hưởng tới kết quả đo (luồng ảo, cỡ pool, cổng, lấy mẫu span), để kết quả
     * của một lần chạy k6 đối chiếu được với cấu hình đã chạy.
     */
    @Bean
    ApplicationListener<ApplicationReadyEvent> perfStartupLog(Environment environment) {
        Logger log = LoggerFactory.getLogger(PerfApplication.class);
        return event -> log.info(
                "Ứng dụng đo tải sẵn sàng: cổng ứng dụng={}, cổng quản lý={}, luồng ảo={}, pool chính={}, pool báo cáo={}, lấy mẫu span={}",
                environment.getProperty("local.server.port"),
                environment.getProperty("local.management.port", environment.getProperty("management.server.port")),
                environment.getProperty("spring.threads.virtual.enabled", "false"),
                environment.getProperty("spring.datasource.hikari.maximum-pool-size"),
                environment.getProperty("mep.reporting.datasource.maximum-pool-size"),
                environment.getProperty("management.tracing.sampling.probability"));
    }
}
