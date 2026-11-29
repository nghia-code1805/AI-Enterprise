package vn.mep.platform.internal.web;

import io.micrometer.tracing.otel.bridge.Slf4JEventListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Tracer không được giữ MDC {@code traceId} (ADR 0019): chỉ code của MEP ({@link TraceIdFilter} ở api, {@code WorkerScope} và
 * {@code OutboxProcessor} ở worker) được ghi khóa {@value TraceIds#MDC_KEY}.
 * <p>
 * Bean mặc định của Spring Boot ({@code otelSlf4JEventListener}) ghi MDC {@code traceId} mỗi khi một scope của span mở và,
 * khi scope đóng, gỡ khóa đó rồi khôi phục id của span trước đó. Ở worker, thứ cần giữ là {@code trace_id} của sự kiện
 * outbox (id của request đã phát sinh nó, MEP tự đặt vào MDC): lần {@code @PreAuthorize} đầu tiên trong handler mở và đóng một
 * observation, tracer xóa hoặc thay giá trị đó bằng id của span {@code @Scheduled} đang bao quanh, nên log, dòng
 * {@code plt.audit_log} và sự kiện outbox nối tiếp ghi sau đó mang sai id hoặc không có id. Ở api không có hại (id của span và
 * id của {@link TraceIdFilter} trùng nhau) nhưng cùng một quy tắc cho cả hai profile thì dễ nhớ hơn.
 * <p>
 * Nên bean này thay bean mặc định ({@code @ConditionalOnMissingBean} của Boot lùi lại) và ghi id của tracer sang khóa
 * {@value #TRACER_TRACE_ID_KEY}; khóa span id giữ {@value #SPAN_ID_KEY} cho mẫu log tương quan của Spring Boot.
 */
@Configuration(proxyBeanMethods = false)
class TracingMdcConfiguration {

    /** Khóa MDC mà tracer ghi trace-id của span đang chạy: khác {@link TraceIds#MDC_KEY} để tracer không đụng tới khóa của MEP. */
    static final String TRACER_TRACE_ID_KEY = "otelTraceId";

    /** Khóa MDC của span id (không tranh chấp với MEP). */
    static final String SPAN_ID_KEY = "spanId";

    @Bean
    Slf4JEventListener otelSlf4JEventListener() {
        return new Slf4JEventListener(TRACER_TRACE_ID_KEY, SPAN_ID_KEY);
    }
}
