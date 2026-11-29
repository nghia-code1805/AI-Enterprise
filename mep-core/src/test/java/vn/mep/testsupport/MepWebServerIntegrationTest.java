package vn.mep.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;

/**
 * Như {@link MepWorkerIntegrationTest} nhưng chạy trên máy chủ web thật ({@code webEnvironment = RANDOM_PORT}) và cổng
 * quản lý ngẫu nhiên ({@code management.server.port=0}). Dùng cho test cần phần mà MockMvc không chạy: filter của
 * container (observation filter của Spring Boot, lần chuyển ERROR sang {@code /error}), header HTTP thật, luồng của
 * Tomcat. Client gọi bằng HTTP tới {@code @LocalServerPort}; token ký tay bằng
 * {@link vn.mep.testsupport.security.LocalJwtIssuer} (issuer và kết nối database do {@link MepWebServerContextInitializer} đặt sớm: web server khởi động trước khi
 * {@code DynamicPropertyRegistrar} kịp chạy).
 * <p>
 * Danh sách proxy tin cậy ({@code server.tomcat.remoteip.internal-proxies}) thu hẹp về loopback {@code 127.0.0.1} để test
 * phân biệt được proxy tin cậy với không tin cậy ({@code 127.0.0.2}) trên cùng một context.
 * <p>
 * <b>Mọi test dùng annotation này giữ y nguyên cấu hình context</b> (không thêm {@code @Import}, {@code @TestPropertySource},
 * {@code @MockitoBean} hay {@code @DynamicPropertySource} riêng) để chia sẻ một context: mỗi context giữ một pool kết nối.
 * Cần bean thăm dò mới thì thêm vào {@link MepWebServerTestConfiguration}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@MepWorkerIntegrationTest
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "management.server.port=0",
            MepIntegrationTest.USER_CLIENTS_PROPERTY,
            MepIntegrationTest.QUIET_SQL_ERROR_LOG_PROPERTY,
            // Proxy tin cậy của RemoteIpValve chỉ là loopback 127.0.0.1 (và IPv6 loopback), không phải mặc định của
            // Tomcat (cả
            // các dải riêng): ForwardedHeadersIT nối từ 127.0.0.2 để có một nguồn không tin cậy mà vẫn chung một
            // context.
            // Dùng [.] thay cho \. vì thuộc tính nội tuyến đọc qua java.util.Properties, nuốt dấu gạch chéo ngược.
            "server.tomcat.remoteip.internal-proxies=127[.]0[.]0[.]1|0:0:0:0:0:0:0:1|::1"
        })
@Import(MepWebServerTestConfiguration.class)
@ContextConfiguration(initializers = MepWebServerContextInitializer.class)
public @interface MepWebServerIntegrationTest {}
