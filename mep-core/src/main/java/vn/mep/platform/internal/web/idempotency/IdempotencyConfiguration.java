package vn.mep.platform.internal.web.idempotency;

import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import vn.mep.platform.internal.web.ApiProblems;

/**
 * Dựng bộ lọc {@code Idempotency-Key} (ADR 0014) cho cả hai profile, vì {@code SecurityConfiguration} dùng chung cho
 * api và worker nhận bean này rồi gắn vào chuỗi bảo mật, ngay sau {@code TenantContextFilter}.
 * <p>
 * Bean kiểu {@code Filter} bị Spring Boot tự đăng ký vào servlet container: bộ lọc sẽ chạy thêm một lần ở ngoài chuỗi
 * bảo mật, khi chưa có người dùng và tenant, và vì là {@code OncePerRequestFilter} nên lần chạy trong chuỗi bảo mật bị
 * bỏ qua (cùng lý do {@code TenantContextFilter} không là bean). {@code FilterRegistrationBean} tắt
 * ({@code setEnabled(false)}) chặn việc tự đăng ký đó.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdempotencyProperties.class)
class IdempotencyConfiguration {

    @Bean
    IdempotencyFilter idempotencyFilter(
            IdempotencyStore store,
            PlatformTransactionManager transactionManager,
            ApiProblems problems,
            IdempotencyProperties properties,
            Clock clock) {
        return new IdempotencyFilter(store, transactionManager, problems, properties, clock);
    }

    @Bean
    FilterRegistrationBean<IdempotencyFilter> idempotencyFilterRegistration(IdempotencyFilter idempotencyFilter) {
        FilterRegistrationBean<IdempotencyFilter> registration = new FilterRegistrationBean<>(idempotencyFilter);
        registration.setEnabled(false);
        return registration;
    }
}
