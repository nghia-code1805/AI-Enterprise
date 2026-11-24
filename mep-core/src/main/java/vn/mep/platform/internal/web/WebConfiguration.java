package vn.mep.platform.internal.web;

import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Đăng ký hạ tầng web dùng chung cho cả hai profile api và worker (worker vẫn có web server cho actuator): filter
 * {@code traceId}, filter nguồn của nhật ký thay đổi và hai resolver nhận tham số phân trang của controller.
 */
@Configuration(proxyBeanMethods = false)
class WebConfiguration implements WebMvcConfigurer {

    /** {@code PageQuery} (offset) và {@code CursorQuery} (keyset) thành tham số controller, ADR 0014. */
    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new PageQueryArgumentResolver());
        resolvers.add(new CursorQueryArgumentResolver());
    }

    /**
     * {@link TraceIdFilter} đứng đầu chuỗi filter, trước cả chuỗi bảo mật, để lỗi 401/403 và mọi dòng log của request
     * đều có {@code traceId}. Chạy ở lần dispatch {@code REQUEST} và lần chuyển {@code ERROR} sang {@code /error}.
     */
    @Bean
    FilterRegistrationBean<TraceIdFilter> traceIdFilter() {
        FilterRegistrationBean<TraceIdFilter> registration = new FilterRegistrationBean<>(new TraceIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ERROR);
        return registration;
    }

    /**
     * {@link AuditOriginFilter} đứng ngay sau {@link TraceIdFilter} và trước chuỗi bảo mật: mọi thay đổi thực thể trong
     * request (kể cả do filter bảo mật hay {@code Idempotency-Key} gây ra) đều có "từ đâu" ghi vào nhật ký thay đổi. Chỉ lần
     * dispatch {@code REQUEST}: lần chuyển {@code ERROR} sang {@code /error} không ghi thay đổi nào.
     */
    @Bean
    FilterRegistrationBean<AuditOriginFilter> auditOriginFilter() {
        FilterRegistrationBean<AuditOriginFilter> registration = new FilterRegistrationBean<>(new AuditOriginFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        return registration;
    }
}
