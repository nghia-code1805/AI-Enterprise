package vn.mep.platform.internal.web;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Đăng ký hạ tầng web dùng chung cho cả hai profile api và worker (worker vẫn có web server cho actuator).
 */
@Configuration(proxyBeanMethods = false)
class WebConfiguration {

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
}
