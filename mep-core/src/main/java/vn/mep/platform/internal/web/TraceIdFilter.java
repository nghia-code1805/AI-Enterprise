package vn.mep.platform.internal.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Đặt {@code traceId} cho cả request (ADR 0014): request attribute {@value TraceIds#REQUEST_ATTRIBUTE} và MDC key
 * {@value TraceIds#MDC_KEY}, nên mọi dòng log trong lúc xử lý và thân lỗi {@code ProblemDetail} mang cùng một giá trị.
 * <p>
 * Chạy cả ở lần chuyển ERROR: container chuyển lỗi sang {@code /error} sau khi lần xử lý đầu đã xong và MDC đã được
 * gỡ, nên filter dùng lại {@code traceId} còn nằm trong request attribute thay vì sinh mới; thân lỗi của
 * {@code ApiErrorController} vì thế khớp dòng log của lỗi gốc. MDC được trả về trạng thái trước filter trong
 * {@code finally}, kể cả khi xử lý ném lỗi, để luồng của container không mang {@code traceId} sang request sau.
 * <p>
 * Không khai báo bean: {@code WebConfiguration} đăng ký filter bằng {@code FilterRegistrationBean}, đứng đầu chuỗi
 * filter, cho kiểu dispatch {@code REQUEST} và {@code ERROR}, ở cả hai profile api và worker.
 */
final class TraceIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = request.getAttribute(TraceIds.REQUEST_ATTRIBUTE) instanceof String existing
                ? existing
                : TraceIds.newTraceId();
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

    /** Lần chuyển ERROR cũng cần {@code traceId} trong MDC: lỗi ghi log ở {@code /error} phải mang đúng giá trị gốc. */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }
}
