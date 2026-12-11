package vn.mep.platform.internal.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import vn.mep.platform.internal.iam.AccessErrorCode;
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
 * <p>
 * {@link MfaRequiredException} (người giữ quyền cần đăng nhập hai lớp mà token chưa thỏa, ADR 0023) không đi qua {@code delegate}:
 * 401 {@code insufficient_user_authentication} kèm {@code acr_values} và {@code max_age} theo RFC 9470, thân {@code MEP-PLT-MFA-REQUIRED}.
 */
final class ProblemAuthenticationEntryPoint implements AuthenticationEntryPoint {

    /** Mô tả lỗi ASCII ngắn của lỗi step-up, đi nguyên vào WWW-Authenticate (RFC 6750 mục 3). */
    static final String MFA_ERROR_DESCRIPTION = "Multi-factor authentication is required for this operation";

    private final AuthenticationEntryPoint delegate;
    private final ApiProblems problems;
    private final MepSecurityProperties.Mfa mfa;

    ProblemAuthenticationEntryPoint(
            AuthenticationEntryPoint delegate, ApiProblems problems, MepSecurityProperties.Mfa mfa) {
        this.delegate = delegate;
        this.problems = problems;
        this.mfa = mfa;
    }

    @Override
    public void commence(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException authException)
            throws IOException, ServletException {
        if (authException instanceof MfaRequiredException) {
            commenceStepUp(request, response);
            return;
        }
        delegate.commence(request, response, authException);
        problems.write(response, problems.withDefaultDetail(CommonErrorCode.UNAUTHENTICATED, request));
    }

    /**
     * 401 step-up theo RFC 9470 (ADR 0023, mục 4): header cho máy ({@code acr_values}, {@code max_age} để client đăng nhập lại đúng mức),
     * thân {@code ProblemDetail} cho người và giao diện. Không nêu mã quyền nào cần MFA.
     */
    private void commenceStepUp(HttpServletRequest request, HttpServletResponse response) throws IOException {
        long maxAgeSeconds = mfa.maxAge().toSeconds();
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader(
                HttpHeaders.WWW_AUTHENTICATE,
                "Bearer error=\"insufficient_user_authentication\", error_description=\"" + MFA_ERROR_DESCRIPTION
                        + "\", acr_values=\"" + mfa.acr() + "\", max_age=\"" + maxAgeSeconds + "\"");
        ProblemDetail problem = problems.of(
                AccessErrorCode.MFA_REQUIRED,
                "Thao tác này cần xác thực hai lớp. Hãy đăng nhập lại và nhập mã xác thực, rồi thực hiện lại.",
                List.of(),
                request);
        problem.setProperty("acr_values", mfa.acr());
        problem.setProperty("max_age", maxAgeSeconds);
        problems.write(response, problem);
    }
}
