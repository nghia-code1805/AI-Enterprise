package vn.mep.platform.internal.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import vn.mep.platform.internal.web.ApiProblems;
import vn.mep.platform.kernel.CommonErrorCode;

/**
 * Điểm trả lời 401 của chuỗi bảo mật: thiếu token, token sai hay hết hạn, hoặc lỗi xác thực ném từ trong controller.
 * <p>
 * Gọi {@code delegate} trước ({@code BearerTokenAuthenticationEntryPoint} của resource server): nó đặt status 401 và
 * header {@code WWW-Authenticate} theo RFC 6750 (mô tả lỗi tiếng Anh ASCII, xem {@code package-info} của gói), không đổi
 * gì ở đó. Sau đó ghi thân {@code ProblemDetail} mã {@code MEP-API-UNAUTHENTICATED} với {@code detail} tiếng Việt (ADR
 * 0014): header cho máy theo chuẩn, thân cho người và giao diện.
 * <p>
 * Gắn ở cả {@code exceptionHandling} lẫn {@code oauth2ResourceServer} của {@link SecurityConfiguration}: cái thứ nhất
 * cho lỗi thoát khỏi controller hay bước kiểm quyền tới {@code ExceptionTranslationFilter}, cái thứ hai cho token bị
 * từ chối ở {@code BearerTokenAuthenticationFilter}.
 */
final class ProblemAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final AuthenticationEntryPoint delegate;
    private final ApiProblems problems;

    ProblemAuthenticationEntryPoint(AuthenticationEntryPoint delegate, ApiProblems problems) {
        this.delegate = delegate;
        this.problems = problems;
    }

    @Override
    public void commence(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException authException)
            throws IOException, ServletException {
        delegate.commence(request, response, authException);
        problems.write(response, problems.withDefaultDetail(CommonErrorCode.UNAUTHENTICATED, request));
    }
}
