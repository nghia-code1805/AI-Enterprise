package vn.mep.integration.core;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementPortType;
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
 * {@link #notFoundFilter()}.
 * <p>
 * <b>Chỉ khớp khi máy chủ quản lý thật sự là một máy chủ riêng, và luôn thất bại theo hướng đóng.</b> Cấu hình phải là
 * {@code ManagementPortType.DIFFERENT} và số cổng thật đọc lười từ {@code local.management.port} phải khác {@code local.server.port}.
 * Ở chế độ cùng cổng ({@code SAME}: không khai, khai rỗng như compose {@code ${VAR:-}}, hoặc bằng cổng ứng dụng) Spring Boot đặt
 * {@code local.management.port} thành <em>bí danh</em> của {@code local.server.port}; chỉ so theo số cổng thì mọi request ở cổng ứng dụng
 * bị coi là request cổng quản lý (prometheus và info thành công khai), nên chế độ đó không bao giờ khớp và luật cũ của cổng ứng dụng giữ
 * nguyên. Cũng không khớp ở {@code DISABLED}, ở test MockMvc (không có máy chủ thật nên không có {@code local.*}) và trước khi máy
 * chủ quản lý khởi động xong.
 */
final class ManagementPortRules {

    private static final String PORT_PROPERTY = "local.management.port";
    private static final String SERVER_PORT_PROPERTY = "local.server.port";

    private static final RequestMatcher SERVED_PATHS = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern("/actuator/health"),
            PathPatternRequestMatcher.pathPattern("/actuator/health/**"),
            PathPatternRequestMatcher.pathPattern("/actuator/info"),
            PathPatternRequestMatcher.pathPattern("/actuator/prometheus"));

    private final Environment environment;

    /** Cấu hình có máy chủ quản lý riêng (cổng khác cổng ứng dụng, hoặc ngẫu nhiên); tính một lần vì cấu hình không đổi sau khi khởi động; cổng thật thì đọc mỗi lần (không nhớ lại) để luôn theo cổng đang dùng. */
    private final boolean separateServerConfigured;

    ManagementPortRules(Environment environment) {
        this.environment = environment;
        this.separateServerConfigured = ManagementPortType.get(environment) == ManagementPortType.DIFFERENT;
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

    /**
     * Cổng thật của máy chủ quản lý, hoặc {@code null} khi không có máy chủ quản lý riêng: cấu hình không phải {@code DIFFERENT}, máy chủ
     * chưa khởi động xong, hoặc hai cổng thật trùng nhau (thất bại theo hướng đóng: luật của cổng ứng dụng áp dụng).
     */
    private @Nullable Integer managementPort() {
        if (!separateServerConfigured) {
            return null;
        }
        Integer management = environment.getProperty(PORT_PROPERTY, Integer.class);
        Integer server = environment.getProperty(SERVER_PORT_PROPERTY, Integer.class);
        if (management == null || server == null || management.equals(server)) {
            return null;
        }
        return management;
    }

    private static boolean isReadMethod(HttpServletRequest request) {
        String method = request.getMethod();
        return HttpMethod.GET.name().equals(method) || HttpMethod.HEAD.name().equals(method);
    }
}
