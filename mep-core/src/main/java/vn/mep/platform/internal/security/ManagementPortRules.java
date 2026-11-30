package vn.mep.platform.internal.security;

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
 * Luật truy cập cho <b>cổng quản lý</b> ({@code management.server.port}, M6): số liệu Prometheus, health và probe chạy ở một
 * cổng riêng, không cùng cổng ứng dụng, và không cần token (Prometheus và probe của hạ tầng không có token; cổng này chỉ mở trong
 * mạng nội bộ của hạ tầng, không mở ra internet hay load balancer của người dùng).
 * <p>
 * <b>Hành vi thực tế của Spring Security với cổng riêng</b> (đã kiểm ở Spring Boot 4.1.3, {@code ManagementPortIT}): Spring Boot dựng
 * một context web con cho cổng quản lý, nhưng chuỗi bộ lọc bảo mật của lõi là <em>cùng một chuỗi</em> phục vụ cả hai cổng (context con tìm
 * bean {@code springSecurityFilterChain} ở context cha). Nên mọi {@code /api/**}, metadata RFC 9728 và {@code /v3/api-docs} đều đi qua
 * chuỗi này trên cổng quản lý nếu không chặn; ngược lại endpoint actuator chỉ được phục vụ ở cổng quản lý (cổng ứng dụng không còn
 * {@code /actuator/**} sau khi tách, dù luật bảo mật của nó giữ nguyên).
 * <p>
 * Hai việc, cả hai chỉ chọn theo <b>cổng cục bộ của kết nối</b> ({@code getLocalPort()}, không theo header nên
 * {@code X-Forwarded-Port} của proxy không đổi được luật áp dụng):
 * <ol>
 *   <li>{@link #notFoundFilter()} đứng đầu chuỗi: trên cổng quản lý, mọi request không phải {@code GET}/{@code HEAD} tới
 *       {@code /actuator/health/**}, {@code /actuator/info}, {@code /actuator/prometheus} nhận 404 ngay, trước cả filter metadata RFC 9728 của resource
 *       server (nó trả lời công khai ở mọi cổng) và trước bước xác thực. Cổng quản lý không phục vụ API nên không có gì để token mở ra:
 *       404 chứ không phải 401/403 để không lộ gì về việc đường dẫn đó có tồn tại ở cổng ứng dụng;</li>
 *   <li>{@link #servedEndpoints()} và {@link #onPort()} cho {@code authorizeHttpRequests}: ba nhóm đường dẫn trên được mở không cần
 *       token, mọi thứ khác trên cổng này {@code denyAll} (lớp thứ hai phòng khi bộ lọc trên bị gỡ).</li>
 * </ol>
 * <b>Chỉ khớp khi máy chủ quản lý thật sự là một máy chủ riêng, và luôn thất bại theo hướng đóng.</b> Cấu hình phải là
 * {@code ManagementPortType.DIFFERENT} (tức {@code management.server.port} có giá trị, khác cổng ứng dụng hoặc là {@code 0}), và số cổng
 * thật đọc lười từ {@code local.management.port} (Spring Boot đặt khi máy chủ quản lý khởi động; cổng ngẫu nhiên cũng có) phải khác
 * {@code local.server.port}. Ở chế độ cùng cổng ({@code SAME}: không khai, khai rỗng như compose {@code ${VAR:-}}, hoặc bằng cổng ứng dụng)
 * Spring Boot đặt {@code local.management.port} thành <em>bí danh</em> của {@code local.server.port}; nếu chỉ so theo số cổng thì mọi request
 * ở cổng ứng dụng bị coi là request cổng quản lý (đóng {@code /api/**}, mở prometheus không token), nên chế độ đó không bao giờ khớp và
 * luật của cổng ứng dụng giữ nguyên. Cũng không khớp ở {@code DISABLED}, ở test MockMvc (không có máy chủ thật nên không có
 * {@code local.*}), và trước khi máy chủ quản lý khởi động xong: request rơi vào luật mặc định (cần token), tức đóng chứ không mở.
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

    /** Filter đứng đầu chuỗi bảo mật; xem Javadoc của lớp. Không khai bean (Spring Boot sẽ đăng ký thêm vào container). */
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
