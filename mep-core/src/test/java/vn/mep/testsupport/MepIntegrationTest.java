package vn.mep.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Nền cho mọi test tích hợp ({@code *IT}): khởi động lõi (profile api) trên PostgreSQL thật của {@link MepPostgres}.
 * Ứng dụng kết nối bằng {@code mep_app}, Flyway chạy bằng {@code mep_owner} (xem {@link MepTestDatabaseConfiguration}).
 * Máy không có Docker thì test tự bỏ qua.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
@Import(MepTestDatabaseConfiguration.class)
public @interface MepIntegrationTest {}
