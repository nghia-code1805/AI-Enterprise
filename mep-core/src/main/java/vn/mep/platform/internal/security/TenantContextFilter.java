package vn.mep.platform.internal.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.mep.platform.internal.web.LogContext;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đặt {@link TenantContext} cho cả phần còn lại của request từ chính principal đã xác thực, nên transaction (ADR 0011)
 * đặt {@code app.tenant_id} theo token. Tenant và người dùng chỉ đến từ {@link CurrentUser} (claim của JWT đã kiểm
 * chứng), không bao giờ từ path, query, header hay body.
 * <p>
 * Chạy ngay sau {@code BearerTokenAuthenticationFilter}: bọc cả kiểm quyền, controller và service. Principal là
 * {@link ServiceClient} hoặc chưa xác thực thì đi tiếp không đặt tenant, nên truy cập bảng có RLS thấy 0 dòng.
 * Cùng lúc đặt MDC {@code tenantId} và {@code userId} cho log ({@link LogContext}, M6): chỉ UUID, mọi dòng log từ chuỗi bảo mật
 * (sau bước xác thực) đến service mang hai giá trị này, và MDC trở lại giá trị cũ khi request xong. Token bị từ chối hay không
 * xác thực thì không có hai khóa đó.
 * <p>
 * Không khai báo bean: Spring Boot tự đăng ký mọi {@code Filter} bean vào servlet container, khiến filter chạy hai
 * lần; {@link SecurityConfiguration} dựng trực tiếp và gắn vào chuỗi bảo mật.
 */
final class TenantContextFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof CurrentUser user)) {
            chain.doFilter(request, response);
            return;
        }
        // MDC mở trước TenantContext, đóng bằng try-with-resources (trả giá trị cũ, kể cả khi lỗi): luồng được dùng
        // lại.
        try (LogContext.Scope ignored = LogContext.open(user.tenantId(), user.userId(), null)) {
            TenantContext.runAs(user.tenantId(), user.userId(), () -> proceed(chain, request, response));
        } catch (ChainFailure failure) {
            failure.rethrow();
        }
    }

    /** {@code Runnable} không ném được ngoại lệ có kiểm tra: gói tạm rồi {@link ChainFailure#rethrow} trả lại nguyên bản. */
    private static void proceed(FilterChain chain, HttpServletRequest request, HttpServletResponse response) {
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException e) {
            throw new ChainFailure(e);
        }
    }

    private static final class ChainFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;

        ChainFailure(Exception cause) {
            super(cause);
        }

        void rethrow() throws ServletException, IOException {
            Throwable cause = getCause();
            if (cause instanceof ServletException servletException) {
                throw servletException;
            }
            throw (IOException) cause;
        }
    }
}
