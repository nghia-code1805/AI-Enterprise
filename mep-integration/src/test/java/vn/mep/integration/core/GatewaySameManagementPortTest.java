package vn.mep.integration.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Chế độ cùng cổng ({@code management.server.port} rỗng, ví dụ compose {@code ${MEP_GATEWAY_MANAGEMENT_PORT:-}}) trên máy chủ thật:
 * Spring Boot đặt {@code local.management.port} thành bí danh của {@code local.server.port}, và luật của cổng quản lý không được khớp
 * theo số cổng đó. Cổng ứng dụng giữ luật cũ: actuator ngoài health đóng (403), health công khai, mọi thứ khác 403. Nếu luật khớp
 * nhầm thì {@code /actuator/prometheus} thành công khai ở cổng ứng dụng.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "management.server.port=")
class GatewaySameManagementPortTest {

    @LocalServerPort
    int port;

    private final HttpClient http =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @Test
    void applicationPortKeepsItsClosedRulesWhenThereIsNoSeparateManagementServer() throws Exception {
        assertThat(get("/actuator/prometheus").statusCode()).isEqualTo(403);
        assertThat(get("/actuator/info").statusCode()).isEqualTo(403);
        assertThat(get("/anything").statusCode()).isEqualTo(403);
        HttpResponse<String> health = get("/actuator/health");
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).doesNotContain("jvm_memory_used_bytes");
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
