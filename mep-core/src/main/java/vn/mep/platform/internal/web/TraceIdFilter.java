package vn.mep.platform.internal.web;

import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Đặt {@code traceId} cho cả request (ADR 0014): request attribute {@value TraceIds#REQUEST_ATTRIBUTE} và MDC key
 * {@value TraceIds#MDC_KEY}, nên mọi dòng log trong lúc xử lý và thân lỗi {@code ProblemDetail} mang cùng một giá trị.
 * <p>
 * Nguồn của {@code traceId} (M6, ADR 0019): span đang chạy của {@link Tracer} (xem {@link TraceIds#fromTracer}), nên request
 * mang {@code traceparent} hợp lệ dùng đúng trace-id đó và log của lõi nối được với bên gọi; không có tracer hay span thì
 * sinh ngẫu nhiên. Filter phải đứng <b>sau</b> observation filter của Spring Boot (nơi mở span, {@code HIGHEST_PRECEDENCE + 1}):
 * đứng trước thì lúc đó chưa có span nên không lấy được trace-id, filter phải sinh id ngẫu nhiên và {@code traceId} không
 * khớp {@code traceparent} của bên gọi (tracer chỉ ghi {@code otelTraceId}/{@code spanId} vào MDC, không đụng
 * {@code traceId}). Chuỗi bảo mật đứng sau cả hai nên lỗi 401/403 mang cùng id.
 * <p>
 * Chạy cả ở lần chuyển ERROR: container chuyển lỗi sang {@code /error} sau khi lần xử lý đầu đã xong và MDC đã được
 * gỡ, nên filter dùng lại {@code traceId} còn nằm trong request attribute thay vì sinh mới; thân lỗi của
 * {@code ApiErrorController} vì thế khớp dòng log của lỗi gốc. MDC được trả về trạng thái trước filter trong
 * {@code finally}, kể cả khi xử lý ném lỗi, để luồng của container không mang {@code traceId} sang request sau.
 * <p>
 * Không khai báo bean: {@code WebConfiguration} đăng ký filter bằng {@code FilterRegistrationBean}, đứng ngay sau
 * observation filter của Spring Boot (không phải đứng đầu chuỗi filter: observation filter đứng trước nó), cho kiểu
 * dispatch {@code REQUEST} và {@code ERROR}, ở cả hai profile api và worker.
 */
final class TraceIdFilter extends OncePerRequestFilter {

    private final @Nullable Tracer tracer;

    /** {@code tracer} là {@code null} khi không có tracing: filter sinh {@code traceId} ngẫu nhiên. */
    TraceIdFilter(@Nullable Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = request.getAttribute(TraceIds.REQUEST_ATTRIBUTE) instanceof String existing
                ? existing
                : newOrFromSpan();
        request.setAttribute(TraceIds.REQUEST_ATTRIBUTE, traceId);
        String previous = MDC.get(TraceIds.MDC_KEY);
        MDC.put(TraceIds.MDC_KEY, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            if (previous == null) {
                MDC.remove(TraceIds.MDC_KEY);
            } else {
                MDC.put(TraceIds.MDC_KEY, previous);
            }
        }
    }

    private String newOrFromSpan() {
        String fromSpan = TraceIds.fromTracer(tracer);
        return fromSpan != null ? fromSpan : TraceIds.newTraceId();
    }

    /** Lần chuyển ERROR cũng cần {@code traceId} trong MDC: lỗi ghi log ở {@code /error} phải mang đúng giá trị gốc. */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }
}
