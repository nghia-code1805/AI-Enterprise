package vn.mep.platform.internal.security;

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
 * Số cổng quản lý đọc lười từ thuộc tính {@code local.management.port} (Spring Boot đặt khi máy chủ quản lý khởi động; cổng ngẫu nhiên
 * cũng có). Không có cổng riêng (test MockMvc, hoặc {@code management.server.port} trùng cổng ứng dụng) thì thuộc tính không có và
 * không request nào khớp: luật cổng ứng dụng giữ nguyên. Trước khi máy chủ quản lý khởi động xong, request tới cổng đó không khớp và
 * rơi vào luật mặc định (cần token), tức đóng chứ không mở.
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

    private @Nullable Integer managementPort() {
        return environment.getProperty(PORT_PROPERTY, Integer.class);
    }

    private static boolean isReadMethod(HttpServletRequest request) {
        String method = request.getMethod();
        return HttpMethod.GET.name().equals(method) || HttpMethod.HEAD.name().equals(method);
    }
}
