package vn.mep.platform.internal.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import vn.mep.platform.internal.web.ApiProblems;
import vn.mep.platform.kernel.CommonErrorCode;

/**
 * Điểm trả lời 403 của chuỗi bảo mật: người dùng đã đăng nhập nhưng thiếu quyền, từ quy tắc đường dẫn của
 * {@link SecurityConfiguration} hay từ {@code @PreAuthorize} ở tầng service (lỗi này không bị advice của Spring MVC
 * bắt mà đi tiếp tới đây).
 * <p>
 * Gọi {@code delegate} trước ({@code BearerTokenAccessDeniedHandler} của resource server): nó đặt status 403 và header
 * {@code WWW-Authenticate}. Principal của lõi là {@code MepAuthenticationToken}, không phải token OAuth2 của Spring,
 * nên delegate chỉ đặt {@code Bearer} trần, không có {@code error="insufficient_scope"}. Sau đó ghi thân
 * {@code ProblemDetail} mã {@code MEP-API-FORBIDDEN} với {@code detail} tiếng Việt (ADR 0014).
 * <p>
 * Gắn ở cả {@code exceptionHandling} lẫn {@code oauth2ResourceServer} của {@link SecurityConfiguration}.
 */
final class ProblemAccessDeniedHandler implements AccessDeniedHandler {

    private final AccessDeniedHandler delegate;
    private final ApiProblems problems;

    ProblemAccessDeniedHandler(AccessDeniedHandler delegate, ApiProblems problems) {
        this.delegate = delegate;
        this.problems = problems;
    }

    @Override
    public void handle(
            HttpServletRequest request, HttpServletResponse response, AccessDeniedException accessDeniedException)
            throws IOException, ServletException {
        delegate.handle(request, response, accessDeniedException);
        problems.write(response, problems.withDefaultDetail(CommonErrorCode.FORBIDDEN, request));
    }
}
