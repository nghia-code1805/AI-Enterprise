package vn.mep.testsupport;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import vn.mep.testsupport.web.MdcRecordingFilter;
import vn.mep.testsupport.web.TraceProbeController;
import vn.mep.testsupport.web.TraceProbeGuard;
import vn.mep.testsupport.web.TraceProbeService;

/**
 * Cấu hình thêm của {@link MepWebServerIntegrationTest} (test chạy trên máy chủ thật):
 * <ul>
 *   <li>{@link MdcRecordingFilter} đứng ngoài cùng, ghi MDC của luồng container trước và sau mọi filter của ứng dụng;</li>
 *   <li>endpoint thăm dò {@code traceId} ({@link TraceProbeController}).</li>
 * </ul>
 * Mọi test dùng annotation đó chung một context nên cấu hình này không được rẽ nhánh theo từng test.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import({TraceProbeController.class, TraceProbeService.class, TraceProbeGuard.class})
public class MepWebServerTestConfiguration {

    @Bean
    MdcRecordingFilter mdcRecordingFilter() {
        return new MdcRecordingFilter();
    }

    @Bean
    FilterRegistrationBean<MdcRecordingFilter> mdcRecordingFilterRegistration(MdcRecordingFilter filter) {
        FilterRegistrationBean<MdcRecordingFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ERROR);
        return registration;
    }
}
