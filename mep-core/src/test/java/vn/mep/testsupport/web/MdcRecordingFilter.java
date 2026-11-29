package vn.mep.testsupport.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.mep.platform.internal.web.TraceIds;

/**
 * Filter ngoài cùng của test chạy trên máy chủ thật: ghi lại MDC {@code traceId} của luồng container <b>trước</b> mọi filter
 * của ứng dụng và <b>sau</b> khi mọi filter đã chạy xong. Giá trị trước còn khác {@code null} nghĩa là request trước trên
 * luồng này đã để rò MDC; giá trị sau khác {@code null} nghĩa là request này để rò cho request sau.
 */
public final class MdcRecordingFilter extends OncePerRequestFilter {

    /** Một lần đi qua filter: luồng, đường dẫn, MDC lúc vào và lúc ra. */
    public record Pass(
            String thread,
            String path,
            @Nullable String mdcOnEntry,
            @Nullable String mdcOnExit) {}

    private final List<Pass> passes = new CopyOnWriteArrayList<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String onEntry = MDC.get(TraceIds.MDC_KEY);
        try {
            chain.doFilter(request, response);
        } finally {
            passes.add(new Pass(
                    Thread.currentThread().getName(), request.getRequestURI(), onEntry, MDC.get(TraceIds.MDC_KEY)));
        }
    }

    /** Chạy cả ở lần chuyển ERROR: đó cũng là một lần container giao việc cho luồng. */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    /** Mọi lần đi qua, theo thứ tự hoàn tất. */
    public List<Pass> passes() {
        return List.copyOf(passes);
    }

    /** Xóa sổ ghi (đầu mỗi test). */
    public void clear() {
        passes.clear();
    }
}
