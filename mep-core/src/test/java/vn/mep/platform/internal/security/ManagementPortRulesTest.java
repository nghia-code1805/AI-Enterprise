package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Ma trận cấu hình cổng của {@code ManagementPortRules} (M6): luật của cổng quản lý chỉ được áp khi máy chủ quản lý thật sự là một
 * máy chủ <b>riêng</b> và request đến đúng cổng đó. Ở chế độ cùng cổng ({@code SAME}: không khai {@code management.server.port}, khai
 * rỗng, hay bằng cổng ứng dụng) Spring Boot đặt {@code local.management.port} thành bí danh của {@code local.server.port}; nếu luật khớp
 * theo số cổng đó thì mọi request ở cổng ứng dụng bị coi là request cổng quản lý (đóng {@code /api/**} và mở prometheus không token):
 * luật phải <b>không bao giờ khớp</b> ở chế độ đó (thất bại theo hướng đóng: luật của cổng ứng dụng áp dụng).
 *
 * <p>Dùng môi trường giả, không dựng context Spring. Bản sao cùng tên ở gateway giữ cùng ma trận (hai bản mã chép riêng không được
 * lệch nhau); chế độ {@code SAME} trên máy chủ thật do {@code GatewaySameManagementPortTest} của gateway kiểm, lõi chỉ kiểm ở đây
 * (không thêm context).
 */
class ManagementPortRulesTest {

    private static final String[] ALL_PATHS = {
        "/actuator/prometheus",
        "/actuator/health",
        "/actuator/health/readiness",
        "/actuator/info",
        "/api/me",
        "/anything"
    };

    /** Chế độ cùng cổng: mọi cách khai khiến Spring Boot coi máy chủ quản lý là chính máy chủ ứng dụng. */
    static Stream<Arguments> sameModes() {
        return Stream.of(
                Arguments.of("không khai management.server.port", null, "8180"),
                Arguments.of("management.server.port rỗng", "", "8180"),
                Arguments.of("management.server.port bằng server.port", "8180", "8180"));
    }

    @ParameterizedTest(name = "cùng cổng: {0}")
    @MethodSource("sameModes")
    void sameModeNeverMatchesAndNeverBlocksTheApplicationPort(String name, String managementPort, String serverPort)
            throws Exception {
        MockEnvironment env = new MockEnvironment().withProperty("server.port", serverPort);
        if (managementPort != null) {
            env.setProperty("management.server.port", managementPort);
        }
        // Bí danh Spring Boot đặt ở chế độ SAME (LocalManagementPortPropertySource): local.management.port =
        // local.server.port.
        env.setProperty("local.server.port", serverPort);
        env.setProperty("local.management.port", serverPort);
        ManagementPortRules rules = new ManagementPortRules(env);

        for (String path : ALL_PATHS) {
            MockHttpServletRequest request = request("GET", path, Integer.parseInt(serverPort));
            assertThat(rules.onPort().matches(request)).as("onPort %s", path).isFalse();
            assertThat(rules.servedEndpoints().matches(request))
                    .as("served %s", path)
                    .isFalse();
            assertThat(passesThrough(rules, request))
                    .as("filter cho qua %s", path)
                    .isTrue();
        }
    }

    @Test
    void noLocalManagementPortPropertyMatchesNothing() throws Exception {
        // Test MockMvc: cổng riêng được cấu hình nhưng không có máy chủ thật nên không có local.management.port.
        MockEnvironment env = new MockEnvironment().withProperty("management.server.port", "8182");
        ManagementPortRules rules = new ManagementPortRules(env);

        for (String path : ALL_PATHS) {
            MockHttpServletRequest request = request("GET", path, 8182);
            assertThat(rules.onPort().matches(request)).isFalse();
            assertThat(passesThrough(rules, request)).isTrue();
        }
    }

    @Test
    void disabledManagementServerMatchesNothing() throws Exception {
        MockEnvironment env = new MockEnvironment()
                .withProperty("management.server.port", "-1")
                .withProperty("server.port", "8180")
                .withProperty("local.server.port", "8180")
                .withProperty("local.management.port", "8182");
        ManagementPortRules rules = new ManagementPortRules(env);

        assertThat(rules.onPort().matches(request("GET", "/actuator/prometheus", 8182)))
                .isFalse();
        assertThat(rules.onPort().matches(request("GET", "/actuator/prometheus", 8180)))
                .isFalse();
    }

    /** Cấu hình khai riêng nhưng hai cổng thật trùng (bí danh): thất bại theo hướng đóng. */
    @Test
    void identicalLocalPortsNeverMatchEvenIfConfiguredDifferent() throws Exception {
        MockEnvironment env = new MockEnvironment()
                .withProperty("management.server.port", "8182")
                .withProperty("server.port", "8180")
                .withProperty("local.server.port", "8180")
                .withProperty("local.management.port", "8180");
        ManagementPortRules rules = new ManagementPortRules(env);

        assertThat(rules.onPort().matches(request("GET", "/actuator/prometheus", 8180)))
                .isFalse();
        assertThat(passesThrough(rules, request("GET", "/api/me", 8180))).isTrue();
    }

    /** Hai máy chủ riêng: cổng cố định hoặc ngẫu nhiên ({@code 0} khi cấu hình, số thật ở {@code local.*}). */
    static Stream<Arguments> differentModes() {
        return Stream.of(
                Arguments.of("cả hai cổng ngẫu nhiên", "0", "0", "9001", "8001"),
                Arguments.of("cổng quản lý ngẫu nhiên", "0", "8180", "9001", "8180"),
                Arguments.of("cổng cố định khác nhau", "8182", "8180", "8182", "8180"));
    }

    @ParameterizedTest(name = "máy chủ riêng: {0}")
    @MethodSource("differentModes")
    void differentModeMatchesOnlyTheManagementConnection(
            String name,
            String managementConfigured,
            String serverConfigured,
            String managementLocal,
            String serverLocal)
            throws Exception {
        MockEnvironment env = new MockEnvironment()
                .withProperty("management.server.port", managementConfigured)
                .withProperty("server.port", serverConfigured)
                .withProperty("local.server.port", serverLocal)
                .withProperty("local.management.port", managementLocal);
        ManagementPortRules rules = new ManagementPortRules(env);
        int managementPort = Integer.parseInt(managementLocal);
        int appPort = Integer.parseInt(serverLocal);

        // Cổng quản lý: GET/HEAD tới ba nhóm được phục vụ đi qua; mọi thứ khác 404 từ filter.
        for (String path : new String[] {
            "/actuator/prometheus",
            "/actuator/health",
            "/actuator/health/liveness",
            "/actuator/health/readiness",
            "/actuator/info"
        }) {
            for (String method : new String[] {"GET", "HEAD"}) {
                MockHttpServletRequest request = request(method, path, managementPort);
                assertThat(rules.onPort().matches(request)).isTrue();
                assertThat(rules.servedEndpoints().matches(request))
                        .as("%s %s", method, path)
                        .isTrue();
                assertThat(passesThrough(rules, request)).isTrue();
            }
            MockHttpServletRequest write = request("POST", path, managementPort);
            assertThat(rules.servedEndpoints().matches(write)).isFalse();
            assertThat(status(rules, write)).as("POST %s", path).isEqualTo(404);
        }
        for (String path : new String[] {
            "/api/me",
            "/v3/api-docs",
            "/anything",
            "/actuator",
            "/actuator/env",
            "/actuator/beans",
            "/.well-known/oauth-protected-resource",
            "/error"
        }) {
            MockHttpServletRequest request = request("GET", path, managementPort);
            assertThat(rules.onPort().matches(request)).isTrue();
            assertThat(rules.servedEndpoints().matches(request)).as(path).isFalse();
            assertThat(status(rules, request)).as(path).isEqualTo(404);
        }

        // Cổng ứng dụng: không khớp gì, filter cho qua.
        for (String path : ALL_PATHS) {
            MockHttpServletRequest request = request("GET", path, appPort);
            assertThat(rules.onPort().matches(request)).as("onPort %s", path).isFalse();
            assertThat(rules.servedEndpoints().matches(request)).isFalse();
            assertThat(passesThrough(rules, request)).isTrue();
        }
    }

    private static MockHttpServletRequest request(String method, String path, int localPort) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setLocalPort(localPort);
        request.setServerPort(localPort);
        return request;
    }

    private static boolean passesThrough(ManagementPortRules rules, MockHttpServletRequest request) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        rules.notFoundFilter().doFilter(request, new MockHttpServletResponse(), chain);
        return chain.getRequest() != null;
    }

    private static int status(ManagementPortRules rules, MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        rules.notFoundFilter().doFilter(request, response, chain);
        assertThat(chain.getRequest())
                .as("filter không được cho request đi tiếp")
                .isNull();
        return response.getStatus();
    }
}
