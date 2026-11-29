package vn.mep.platform.internal.web;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

/**
 * {@code traceId} của một request (ADR 0014): 32 ký tự hex thường, cùng dạng trace-id của W3C, để người dùng đọc cho
 * bộ phận hỗ trợ và để tra dòng log tương ứng. Giá trị nằm ở hai chỗ: request attribute {@value #REQUEST_ATTRIBUTE}
 * (sống qua lần chuyển {@code /error} của container) và MDC key {@value #MDC_KEY} (cho mọi dòng log của luồng đang xử
 * lý request). {@link TraceIdFilter} đặt cả hai ở đầu request.
 * <p>
 * Có tracing (M6, ADR 0019) thì nguồn của giá trị là span đang chạy của tracer ({@link #fromTracer}): request mang
 * {@code traceparent} hợp lệ thì dùng đúng trace-id của nó, không thì tracer sinh trace-id mới; span không được lấy mẫu
 * vẫn có trace-id hợp lệ nên id vẫn lan truyền và vào log. Không có tracer hay không có span thì {@link #newTraceId()} như
 * trước. Dạng 32 hex và hai tên trên không đổi.
 */
public final class TraceIds {

    /** Key trong MDC của SLF4J. */
    public static final String MDC_KEY = "traceId";

    /** Tên request attribute giữ {@code traceId} của request. */
    public static final String REQUEST_ATTRIBUTE = "vn.mep.traceId";

    /** Dạng trace-id của W3C: 32 hex thường. */
    private static final Pattern TRACE_ID_FORMAT = Pattern.compile("[0-9a-f]{32}");

    private static final HexFormat HEX = HexFormat.of();

    private TraceIds() {}

    /**
     * {@code traceId} mới: 128 bit ngẫu nhiên viết thành 32 hex thường, không bao giờ toàn số 0 (W3C coi đó là không
     * hợp lệ). Chỉ để phân biệt request, không phải bí mật, nên không cần nguồn ngẫu nhiên mật mã.
     */
    public static String newTraceId() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        long high;
        long low;
        do {
            high = random.nextLong();
            low = random.nextLong();
        } while (high == 0 && low == 0);
        return HEX.toHexDigits(high) + HEX.toHexDigits(low);
    }

    /**
     * {@code traceId} của span đang chạy trên luồng này, hoặc {@code null} nếu không có tracer, không có span hay id không
     * đúng dạng 32 hex thường khác toàn số 0 (tracer no-op trả chuỗi rỗng). Gọi sau khi observation filter của Spring Boot đã
     * mở span của request.
     */
    public static @Nullable String fromTracer(@Nullable Tracer tracer) {
        if (tracer == null) {
            return null;
        }
        Span span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        String traceId = span.context().traceId();
        return isValid(traceId) ? traceId : null;
    }

    /** {@code true} nếu {@code traceId} là 32 hex thường và không toàn số 0. */
    static boolean isValid(@Nullable String traceId) {
        return traceId != null
                && TRACE_ID_FORMAT.matcher(traceId).matches()
                && !traceId.chars().allMatch(c -> c == '0');
    }

    /**
     * {@code traceId} của request: lấy ở request attribute; không có thì lấy ở MDC; không có nữa (code chạy ngoài
     * {@link TraceIdFilter}) thì sinh mới. Giá trị lấy từ MDC hay sinh mới được gắn vào request để mọi lần gọi sau trong
     * cùng request trả cùng một giá trị.
     */
    public static String current(HttpServletRequest request) {
        if (request.getAttribute(REQUEST_ATTRIBUTE) instanceof String traceId) {
            return traceId;
        }
        String fromMdc = MDC.get(MDC_KEY);
        String traceId = fromMdc != null ? fromMdc : newTraceId();
        request.setAttribute(REQUEST_ATTRIBUTE, traceId);
        return traceId;
    }
}
