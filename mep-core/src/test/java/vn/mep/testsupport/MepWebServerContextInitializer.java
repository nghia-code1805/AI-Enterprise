package vn.mep.testsupport;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import vn.mep.testsupport.security.LocalJwtIssuer;

/**
 * Đặt sớm các thuộc tính mà {@code DynamicPropertyRegistrar} không kịp đặt ở context chạy máy chủ web thật: Spring Boot khởi
 * động web server ngay ở {@code onRefresh}, tạo luôn các filter (kéo theo JPA, DataSource, Flyway, bộ giải mã JWT) trước khi
 * {@code DynamicPropertyRegistrar} của {@link MepTestDatabaseConfiguration} chạy, nên kết nối rơi về giá trị mặc định
 * ({@code localhost:55432}). Gồm kết nối PostgreSQL của {@link MepPostgres} (cùng danh sách với
 * {@link MepTestDatabaseConfiguration}) và issuer của {@link LocalJwtIssuer}.
 */
public final class MepWebServerContextInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    /** {@code sub} của người dùng có quyền {@code platform.actuator:read} trong context chạy máy chủ web thật. */
    public static final String ACTUATOR_READER = "0193a000-0000-7000-8000-0000000000e0";

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        Map<String, Supplier<Object>> suppliers = new LinkedHashMap<>();
        MepTestDatabaseConfiguration.databaseProperties(suppliers::put);
        suppliers.put("spring.security.oauth2.resourceserver.jwt.issuer-uri", LocalJwtIssuer::issuer);
        // Một người dùng cố định có quyền xem actuator (ManagementPortIT kiểm /actuator/prometheus trên cổng ứng dụng:
        // 200 có quyền,
        // 403 thiếu quyền). Context của annotation này không có profile dev nên không có quyền cấu hình sẵn nào khác.
        suppliers.put("mep.security.static-grants." + ACTUATOR_READER + "[0]", () -> "platform.actuator:read");
        Map<String, Object> properties = new LinkedHashMap<>();
        suppliers.forEach((key, supplier) -> properties.put(key, supplier.get()));
        context.getEnvironment()
                .getPropertySources()
                .addFirst(new MapPropertySource("mepWebServerTestProperties", properties));
    }
}
