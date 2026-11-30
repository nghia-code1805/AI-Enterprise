package vn.mep.integration.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Cổng quản lý riêng của gateway (M6): {@code GET /actuator/prometheus}, {@code /actuator/info} và health chạy ở cổng quản lý không cần
 * token; mọi đường dẫn khác ở đó là 404. Cổng ứng dụng giữ luật cũ (chỉ health công khai về mặt bảo mật, mọi thứ khác 403) và actuator
 * không còn được phục vụ ở đó. Chạy trên máy chủ thật với cổng ứng dụng và cổng quản lý ngẫu nhiên.
 * <p>
 * Probe gọi {@code /actuator/health/liveness} và {@code /actuator/health/readiness} ở cổng quản lý; readiness của gateway chỉ gồm
 * {@code readinessState} (gateway chưa có database).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "management.server.port=0")
class GatewayManagementTest {

    @LocalServerPort
    int appPort;

    @LocalManagementPort
    int managementPort;

    private final HttpClient http =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @Test
    void prometheusOnTheManagementPortNeedsNoTokenAndCarriesStaticTags() throws Exception {
        HttpResponse<String> scrape = get(managementPort, "/actuator/prometheus", Map.of());

        assertThat(scrape.statusCode()).isEqualTo(200);
        assertThat(scrape.body())
                .contains("jvm_memory_used_bytes")
                .contains("application=\"mep-integration\"")
                .contains("role=\"gateway\"");
    }

    @Test
    void healthGroupsAndInfoAreServedOnTheManagementPort() throws Exception {
        HttpResponse<String> readiness = get(managementPort, "/actuator/health/readiness", Map.of());
        assertThat(readiness.statusCode()).isEqualTo(200);
        assertThat(readiness.body()).contains("\"status\":\"UP\"").contains("readinessState");
        assertThat(get(managementPort, "/actuator/health/liveness", Map.of()).statusCode())
                .isEqualTo(200);
        assertThat(get(managementPort, "/actuator/health", Map.of()).statusCode())
                .isEqualTo(200);
        assertThat(get(managementPort, "/actuator/info", Map.of()).statusCode()).isEqualTo(200);
    }

    @ParameterizedTest(name = "cổng quản lý {0} → 404")
    @ValueSource(
            strings = {
                "/anything",
                "/actuator",
                "/actuator/env",
                "/actuator/beans",
                "/oauth2/authorization/mep-core",
                "/login",
                "/error"
            })
    void everythingElseOnTheManagementPortIsNotFound(String path) throws Exception {
        assertThat(get(managementPort, path, Map.of()).statusCode()).as(path).isEqualTo(404);
    }

    @Test
    void applicationPortKeepsItsRulesAndDoesNotServeActuator() throws Exception {
        // Luật bảo mật của cổng ứng dụng: gateway không có endpoint actuator ở cổng này và chuỗi bảo mật từ chối mọi
        // đường dẫn (kể cả health) bằng 403; health chỉ có ở cổng quản lý.
        assertThat(get(appPort, "/actuator/prometheus", Map.of()).statusCode()).isEqualTo(403);
        assertThat(get(appPort, "/actuator/info", Map.of()).statusCode()).isEqualTo(403);
        assertThat(get(appPort, "/anything", Map.of()).statusCode()).isEqualTo(403);
        assertThat(get(appPort, "/actuator/health", Map.of()).statusCode()).isEqualTo(403);
    }

    @Test
    void forwardedPortHeaderCannotSwapTheRulesOfThePorts() throws Exception {
        assertThat(get(
                                appPort,
                                "/actuator/prometheus",
                                Map.of("X-Forwarded-Proto", "http", "X-Forwarded-Port", String.valueOf(managementPort)))
                        .statusCode())
                .isEqualTo(403);
        assertThat(get(
                                managementPort,
                                "/anything",
                                Map.of("X-Forwarded-Proto", "http", "X-Forwarded-Port", String.valueOf(appPort)))
                        .statusCode())
                .isEqualTo(404);
    }

    @Test
    void writesOnTheManagementPortAreNotFound() throws Exception {
        for (String path : new String[] {"/actuator/prometheus", "/actuator/health", "/anything"}) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + managementPort + path))
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build();
            assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
                    .as(path)
                    .isEqualTo(404);
        }
    }

    private HttpResponse<String> get(int port, String path, Map<String, String> headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .GET();
        headers.forEach(request::header);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
