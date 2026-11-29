package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * {@link TraceIdFilter}: mỗi request một {@code traceId} 32 hex thường trong MDC suốt lúc xử lý, không sót sang request
 * sau trên cùng luồng (kể cả khi xử lý ném lỗi), và lần chuyển {@code /error} dùng lại đúng {@code traceId} của request
 * gốc để thân lỗi và dòng log khớp nhau.
 */
class TraceIdFilterTest {

    private static final String TRACE_ID_PATTERN = "^[0-9a-f]{32}$";

    private final TraceIdFilter filter = new TraceIdFilter(null);

    /** {@code traceId} trong MDC tại thời điểm chain chạy, theo thứ tự từng request. */
    private final List<String> seenInChain = new ArrayList<>();

    private final FilterChain recordingChain = (request, response) -> seenInChain.add(MDC.get(TraceIds.MDC_KEY));

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void setsTraceIdForTheRequestAndClearsMdcAfterwards() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/me");

        filter.doFilter(request, new MockHttpServletResponse(), recordingChain);

        assertThat(seenInChain).singleElement().asString().matches(TRACE_ID_PATTERN);
        assertThat(request.getAttribute(TraceIds.REQUEST_ATTRIBUTE)).isEqualTo(seenInChain.getFirst());
        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();

        FilterChain failingChain = (req, res) -> {
            seenInChain.add(MDC.get(TraceIds.MDC_KEY));
            throw new ServletException("xử lý hỏng");
        };
        assertThatThrownBy(() -> filter.doFilter(
                        new MockHttpServletRequest("GET", "/api/me"), new MockHttpServletResponse(), failingChain))
                .isInstanceOf(ServletException.class);

        assertThat(seenInChain).hasSize(2).last().asString().matches(TRACE_ID_PATTERN);
        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();
    }

    @Test
    void eachRequestGetsItsOwnTraceId() throws Exception {
        filter.doFilter(new MockHttpServletRequest("GET", "/api/me"), new MockHttpServletResponse(), recordingChain);
        filter.doFilter(new MockHttpServletRequest("GET", "/api/me"), new MockHttpServletResponse(), recordingChain);

        assertThat(seenInChain).hasSize(2).doesNotHaveDuplicates().allMatch(id -> id.matches(TRACE_ID_PATTERN));
    }

    @Test
    void errorDispatchReusesTheOriginalTraceId() throws Exception {
        String original = "0123456789abcdef0123456789abcdef";
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(TraceIds.REQUEST_ATTRIBUTE, original);

        filter.doFilter(request, new MockHttpServletResponse(), recordingChain);

        assertThat(seenInChain).containsExactly(original);
        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();
    }

    /** Có span đang chạy thì {@code traceId} là trace-id của span (cả khi span không được lấy mẫu), ở request attribute lẫn MDC. */
    @Test
    void takesTheTraceIdFromTheCurrentSpan() throws Exception {
        String fromSpan = "4bf92f3577b34da6a3ce929d0e0e4736";
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/me");

        new TraceIdFilter(tracerWithTraceId(fromSpan)).doFilter(request, new MockHttpServletResponse(), recordingChain);

        assertThat(seenInChain).containsExactly(fromSpan);
        assertThat(request.getAttribute(TraceIds.REQUEST_ATTRIBUTE)).isEqualTo(fromSpan);
        assertThat(MDC.get(TraceIds.MDC_KEY)).isNull();
    }

    /** Tracer no-op (tắt tracing nhưng vẫn có bean) trả id rỗng hoặc toàn số 0: bỏ qua, sinh ngẫu nhiên như khi không có tracer. */
    @Test
    void ignoresAnInvalidTraceIdFromTheTracer() throws Exception {
        for (String invalid : new String[] {"", "0".repeat(32), "ABCDEF0123456789ABCDEF0123456789", "abc"}) {
            seenInChain.clear();
            new TraceIdFilter(tracerWithTraceId(invalid))
                    .doFilter(
                            new MockHttpServletRequest("GET", "/api/me"),
                            new MockHttpServletResponse(),
                            recordingChain);

            assertThat(seenInChain)
                    .singleElement()
                    .asString()
                    .matches(TRACE_ID_PATTERN)
                    .isNotEqualTo(invalid);
        }
    }

    @Test
    void generatesATraceIdWhenThereIsNoCurrentSpan() throws Exception {
        Tracer tracer = mock(Tracer.class);
        when(tracer.currentSpan()).thenReturn(null);

        new TraceIdFilter(tracer)
                .doFilter(new MockHttpServletRequest("GET", "/api/me"), new MockHttpServletResponse(), recordingChain);

        assertThat(seenInChain).singleElement().asString().matches(TRACE_ID_PATTERN);
    }

    /** Lần chuyển ERROR dùng lại id của request gốc dù tracer đang trả id khác (observation filter không chạy ở lần đó). */
    @Test
    void errorDispatchPrefersTheRequestAttributeOverTheTracer() throws Exception {
        String original = "0123456789abcdef0123456789abcdef";
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(TraceIds.REQUEST_ATTRIBUTE, original);

        new TraceIdFilter(tracerWithTraceId("4bf92f3577b34da6a3ce929d0e0e4736"))
                .doFilter(request, new MockHttpServletResponse(), recordingChain);

        assertThat(seenInChain).containsExactly(original);
    }

    private static Tracer tracerWithTraceId(String traceId) {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn(traceId);
        return tracer;
    }
}
