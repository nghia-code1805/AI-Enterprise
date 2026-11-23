package vn.mep.platform.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.MDC;

/**
 * {@code traceId} của một request (ADR 0014): 32 ký tự hex thường, cùng dạng trace-id của W3C, để người dùng đọc cho
 * bộ phận hỗ trợ và để tra dòng log tương ứng. Giá trị nằm ở hai chỗ: request attribute {@value #REQUEST_ATTRIBUTE}
 * (sống qua lần chuyển {@code /error} của container) và MDC key {@value #MDC_KEY} (cho mọi dòng log của luồng đang xử
 * lý request). {@link TraceIdFilter} đặt cả hai ở đầu request.
 * <p>
 * M6 bật tracing thì nguồn của giá trị chuyển sang tracer; dạng 32 hex và hai tên trên giữ nguyên.
 */
public final class TraceIds {

    /** Key trong MDC của SLF4J. */
    public static final String MDC_KEY = "traceId";

    /** Tên request attribute giữ {@code traceId} của request. */
    public static final String REQUEST_ATTRIBUTE = "vn.mep.traceId";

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
