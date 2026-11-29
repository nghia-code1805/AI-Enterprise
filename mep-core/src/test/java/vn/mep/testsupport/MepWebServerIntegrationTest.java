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
        properties = {"management.server.port=0"})
@Import(MepWebServerTestConfiguration.class)
@ContextConfiguration(initializers = MepWebServerContextInitializer.class)
public @interface MepWebServerIntegrationTest {}
