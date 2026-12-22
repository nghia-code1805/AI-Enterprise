package vn.mep.testsupport;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import javax.sql.DataSource;
import net.ttddyy.dsproxy.support.ProxyDataSource;
import net.ttddyy.dsproxy.support.ProxyDataSourceBuilder;
import org.flywaydb.core.api.Location;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistrar;
import vn.mep.testsupport.sample.MasterDataUsageProbe;
import vn.mep.testsupport.sample.SampleVoucherController;
import vn.mep.testsupport.sample.SampleVoucherService;
import vn.mep.testsupport.sample.TestStockMoveSources;

/**
 * Cấu hình dùng chung cho test tích hợp, nạp bởi {@link MepIntegrationTest}: trỏ ứng dụng vào PostgreSQL của
 * {@link MepPostgres} với đúng cặp role như môi trường thật (ứng dụng {@code mep_app}, Flyway {@code mep_owner}),
 * và nạp thêm migration chỉ dùng cho test (schema {@code tst}).
 * <p>
 * Cũng nạp sẵn service/controller của chứng từ mẫu ({@link SampleVoucherService}, {@link SampleVoucherController}): khung
 * chứng từ cần một endpoint để kiểm lỗi đầu–cuối, mà thêm bằng {@code @Import} ở từng test sẽ tách context Spring (mỗi context
 * giữ một pool kết nối). Số chứng từ do bộ cấp số thật của {@code platform} cấp ({@code plt.doc_sequence}); controller
 * {@code @Hidden} nên không vào {@code openapi.json}. Cùng lý do, nạp sẵn {@link MasterDataUsageProbe} (cổng
 * {@code MasterDataUsage} của test, mặc định không báo bản ghi nào đang được dùng).
 */
@TestConfiguration(proxyBeanMethods = false)
@Import({
    SampleVoucherService.class,
    SampleVoucherController.class,
    MasterDataUsageProbe.class,
    TestStockMoveSources.Receipt.class,
    TestStockMoveSources.Issue.class
})
public class MepTestDatabaseConfiguration {

    /** Thư mục migration của test (schema {@code tst}); không nằm trong JAR chạy thật. */
    static final String TEST_MIGRATION_LOCATION = "classpath:db/testmigration";

    /** Cỡ pool Hikari của mỗi context test; {@code ConnectionPoolIT} ghim con số này. */
    public static final int TEST_POOL_SIZE = 5;

    @Bean
    DynamicPropertyRegistrar mepDatabaseProperties() {
        return registry -> databaseProperties(registry::add);
    }

    /**
     * Thuộc tính kết nối database của test, giá trị tính lười ({@link Supplier}). Dùng cho {@link DynamicPropertyRegistrar}
     * ở trên và cho {@link MepWebServerContextInitializer}: context chạy máy chủ web thật dựng filter ngay ở {@code onRefresh},
     * trước khi {@code DynamicPropertyRegistrar} kịp đặt thuộc tính, nên cần bộ khởi tạo đặt sớm hơn.
     */
    static void databaseProperties(BiConsumer<String, Supplier<Object>> sink) {
        sink.accept("spring.datasource.url", MepPostgres::jdbcUrl);
        sink.accept("spring.datasource.username", () -> MepPostgres.APP);
        sink.accept("spring.datasource.password", () -> MepPostgres.APP);
        // Pool nhỏ: mỗi context Spring được cache giữ một pool, nhiều context cùng sống trong một lượt chạy.
        // Test đa luồng cần hơn 5 kết nối cùng lúc thì chỉnh test, không nới pool.
        sink.accept("spring.datasource.hikari.maximum-pool-size", () -> TEST_POOL_SIZE);
        sink.accept("spring.datasource.hikari.minimum-idle", () -> 1);
        // Kết nối bị mượn quá 60 giây mà chưa trả: Hikari ghi "Apparent connection leak detected" kèm stack trace.
        sink.accept("spring.datasource.hikari.leak-detection-threshold", () -> 60_000);
        sink.accept("spring.flyway.user", () -> MepPostgres.OWNER);
        sink.accept("spring.flyway.password", () -> MepPostgres.OWNER);
    }

    /**
     * Đồng hồ chỉnh tay được, thay bean {@code Clock} thật cho mọi nơi nhận {@code Clock} ({@code @Primary}).
     * Thời điểm khởi đầu cố định (giờ Việt Nam 08:00 ngày 15/01/2026); test nào cần mốc riêng thì tự đặt lại.
     */
    @Bean
    @Primary
    MutableClock mutableClock() {
        return new MutableClock(Instant.parse("2026-01-15T01:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    }

    /**
     * Bọc mọi {@link DataSource} của ứng dụng bằng proxy đếm câu SQL ({@code datasource-proxy}) cho {@link SqlCounter}.
     * Phải là {@code static}: {@code BeanPostProcessor} được tạo rất sớm, trước các bean cấu hình thường. Bỏ qua
     * {@code DataSource} đã là proxy để không bọc hai lần.
     */
    @Bean
    static BeanPostProcessor sqlCountingDataSourcePostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof DataSource dataSource && !(bean instanceof ProxyDataSource)) {
                    return ProxyDataSourceBuilder.create(dataSource)
                            .name("mep")
                            .countQuery()
                            .build();
                }
                return bean;
            }
        };
    }

    /** Nối thư mục migration của test vào danh sách {@code spring.flyway.locations} sẵn có, không thay thế. */
    @Bean
    FlywayConfigurationCustomizer testMigrationLocation() {
        return MepTestDatabaseConfiguration::addTestMigrationLocation;
    }

    /**
     * Thêm thư mục migration của test vào cấu hình Flyway, giữ nguyên các thư mục sẵn có. Dùng chung với ứng dụng đo tải
     * ({@code vn.mep.testsupport.perf.PerfConfiguration}), cũng cần schema {@code tst} nhưng không kéo cả cấu hình test này.
     */
    public static void addTestMigrationLocation(FluentConfiguration configuration) {
        List<String> locations = new ArrayList<>();
        for (Location location : configuration.getLocations()) {
            locations.add(location.getDescriptor());
        }
        locations.add(TEST_MIGRATION_LOCATION);
        configuration.locations(locations.toArray(String[]::new));
    }
}
