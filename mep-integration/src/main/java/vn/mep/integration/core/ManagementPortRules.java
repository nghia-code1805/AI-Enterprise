package vn.mep.integration.core;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Luật truy cập cho <b>cổng quản lý</b> ({@code management.server.port}, M6) của gateway, cùng thiết kế với bản của lõi
 * ({@code vn.mep.platform.internal.security.ManagementPortRules}; gateway không phụ thuộc mã của lõi nên giữ một bản riêng).
 * Số liệu Prometheus, health và probe chạy ở cổng riêng, không cần token, và chỉ mở trong mạng nội bộ của hạ tầng.
 * <p>
 * Chuỗi bộ lọc bảo mật là một chuỗi chung cho cả hai cổng (Spring Boot dựng context con cho cổng quản lý nhưng dùng lại bean
 * {@code springSecurityFilterChain} của context cha), nên luật phải tự phân biệt hai cổng, và chỉ theo <b>cổng cục bộ của kết nối</b>
 * (không theo header, nên {@code X-Forwarded-Port} không đổi được luật). Ở cổng quản lý, chỉ {@code GET}/{@code HEAD} tới
 * {@code /actuator/health/**}, {@code /actuator/info}, {@code /actuator/prometheus} được phục vụ; mọi thứ khác nhận 404 ngay từ
 * {@link #notFoundFilter()}. Số cổng đọc lười từ {@code local.management.port}; không có cổng riêng (test MockMvc) thì không request
 * nào khớp và luật của cổng ứng dụng giữ nguyên.
 */
final class ManagementPortRules {

    private static final String PORT_PROPERTY = "local.management.port";

    private static final RequestMatcher SERVED_PATHS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern("/actuator/health"),
            PathPatternRequestMatcher.pathPattern("/actuator/health/**"),
            PathPatternRequestMatcher.pathPattern("/actuator/info"),
            PathPatternRequestMatcher.pathPattern("/actuator/prometheus"));

    private final Environment environment;

    ManagementPortRules(Environment environment) {
        this.environment = environment;
    }

    /** Request đến bằng kết nối vào cổng quản lý. */
    RequestMatcher onPort() {
        return request -> {
            Integer port = managementPort();
            return port != null && request.getLocalPort() == port;
        };
    }

    /** Request {@code GET}/{@code HEAD} tới ba nhóm đường dẫn được phục vụ không cần token, ở cổng quản lý. */
    RequestMatcher servedEndpoints() {
        RequestMatcher onPort = onPort();
        return request -> onPort.matches(request) && isReadMethod(request) && SERVED_PATHS.matches(request);
    }

    /** Filter đứng đầu chuỗi bảo mật; không khai bean (Spring Boot sẽ đăng ký thêm vào container). */
    OncePerRequestFilter notFoundFilter() {
        RequestMatcher onPort = onPort();
        RequestMatcher served = servedEndpoints();
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                if (onPort.matches(request) && !served.matches(request)) {
                    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    return;
                }
                chain.doFilter(request, response);
            }
        };
    }

    private @Nullable Integer managementPort() {
        return environment.getProperty(PORT_PROPERTY, Integer.class);
    }

    private static boolean isReadMethod(HttpServletRequest request) {
        String method = request.getMethod();
        return HttpMethod.GET.name().equals(method) || HttpMethod.HEAD.name().equals(method);
    }
}
