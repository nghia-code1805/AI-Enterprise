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

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        Map<String, Supplier<Object>> suppliers = new LinkedHashMap<>();
        MepTestDatabaseConfiguration.databaseProperties(suppliers::put);
        suppliers.put("spring.security.oauth2.resourceserver.jwt.issuer-uri", LocalJwtIssuer::issuer);
        Map<String, Object> properties = new LinkedHashMap<>();
        suppliers.forEach((key, supplier) -> properties.put(key, supplier.get()));
        context.getEnvironment()
                .getPropertySources()
                .addFirst(new MapPropertySource("mepWebServerTestProperties", properties));
    }
}
