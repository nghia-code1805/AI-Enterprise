package vn.mep.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Nền cho mọi test tích hợp ({@code *IT}): khởi động lõi (profile api) trên PostgreSQL thật của {@link MepPostgres}.
 * Ứng dụng kết nối bằng {@code mep_app}, Flyway chạy bằng {@code mep_owner} (xem {@link MepTestDatabaseConfiguration}).
 * Máy không có Docker thì test tự bỏ qua. Trước mỗi test, {@link MepTestStateReset} đặt lại đồng hồ và bộ đếm SQL.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@SpringBootTest(properties = MepIntegrationTest.USER_CLIENTS_PROPERTY)
@Testcontainers(disabledWithoutDocker = true)
@Import(MepTestDatabaseConfiguration.class)
@ExtendWith(MepTestStateReset.class)
public @interface MepIntegrationTest {

    /**
     * Client được cấp token người dùng trong test: {@code mep-web} (mặc định production) và {@code mep-dev-cli} (token ký tay của
     * {@code LocalJwtIssuer} và token Keycloak của người dùng mẫu). Khai ở đây thay cho việc nới mặc định production; {@code
     * MepWebServerIntegrationTest} lặp lại giá trị này vì có {@code @SpringBootTest} riêng thay thế cái ở đây.
     */
    String USER_CLIENTS_PROPERTY = "mep.security.user-clients=mep-web,mep-dev-cli";
}
