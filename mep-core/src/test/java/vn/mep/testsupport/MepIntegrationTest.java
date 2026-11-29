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
@SpringBootTest(
        properties = {
            MepIntegrationTest.USER_CLIENTS_PROPERTY,
            MepIntegrationTest.QUIET_SQL_ERROR_LOG_PROPERTY,
            MepIntegrationTest.NO_MANAGEMENT_PORT_PROPERTY
        })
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

    /**
     * Hạ nhiễu log của test: logger {@code org.hibernate.orm.jdbc.error} ghi {@code HHH000247} và thông điệp SQL ở mức {@code WARN}
     * mỗi khi một câu lệnh lỗi, kể cả lỗi mà test cố ý gây ra (trigger chặn chứng từ, ràng buộc, giá trị quá dài) và đã khẳng định
     * ở chính test đó. Chỉ logger này lên {@code ERROR}: mọi WARN/ERROR khác (của ứng dụng, {@code ApiProblems}, Spring, Hikari) giữ
     * nguyên, và một câu SQL lỗi không lường trước vẫn làm test đỏ bằng ngoại lệ của nó. Dùng thuộc tính này, không dùng
     * {@code logback-test.xml}: file đó thay cả cấu hình log mặc định của Spring Boot nên console JSON ({@code StructuredLoggingIT})
     * không còn áp dụng. {@code MepWebServerIntegrationTest} lặp lại giá trị vì có {@code @SpringBootTest} riêng.
     */
    String QUIET_SQL_ERROR_LOG_PROPERTY = "logging.level.org.hibernate.orm.jdbc.error=ERROR";

    /**
     * Bỏ cổng quản lý riêng ({@code management.server.port} của {@code application-api.yml}/{@code application-worker.yml}, M6) cho test
     * MockMvc: không có máy chủ thật thì cổng riêng làm actuator biến khỏi cổng ứng dụng (mọi {@code /actuator/**} thành 404), trong khi các
     * test này kiểm luật bảo mật của actuator trên cổng ứng dụng như trước. Giá trị rỗng là "không đặt". Cổng quản lý thật do
     * {@code MepWebServerIntegrationTest} (cổng ngẫu nhiên) và {@code ManagementPortIT} kiểm; annotation đó lặp lại các thuộc tính vì có
     * {@code @SpringBootTest} riêng.
     */
    String NO_MANAGEMENT_PORT_PROPERTY = "management.server.port=";
}
