package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroups;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import vn.mep.testsupport.MepWebServerContextInitializer;
import vn.mep.testsupport.MepWebServerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.security.LocalJwtIssuer;
import vn.mep.testsupport.web.TraceProbeController;

/**
 * Cổng quản lý riêng (M6, {@code management.server.port}): số liệu Prometheus, health và probe chạy ở một cổng khác cổng ứng
 * dụng, không cần token, và chỉ ba nhóm đường dẫn ({@code /actuator/health/**}, {@code /actuator/info},
 * {@code /actuator/prometheus}) trả lời ở đó; mọi thứ khác (kể cả {@code /api/**}, {@code /v3/api-docs}, metadata RFC 9728, actuator
 * chưa mở) là 404, có hay không có token. Cổng ứng dụng giữ luật cũ: {@code /actuator/prometheus} cần quyền
 * {@code platform.actuator:read}, health công khai.
 * <p>
 * Chạy trên máy chủ thật ({@code @MepWebServerIntegrationTest}: cổng ứng dụng và cổng quản lý đều ngẫu nhiên, profile
 * {@code api,worker} nên có cả số liệu {@code mep_outbox_*} của worker). Phân biệt hai cổng bằng cổng cục bộ của kết nối chứ không
 * bằng header, nên header {@code X-Forwarded-Port} từ proxy tin cậy không đổi được luật áp dụng.
 */
@MepWebServerIntegrationTest
class ManagementPortIT {

    private static final Pattern UUID_PATTERN =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    @LocalServerPort
    int appPort;

    @LocalManagementPort
    int managementPort;

    @Autowired
    MutableClock clock;

    @Autowired
    HealthEndpointGroups healthGroups;

    private final HttpClient http =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    // ---- (a) số liệu trên cổng quản lý ----

    @Test
    void prometheusOnTheManagementPortNeedsNoTokenAndCarriesTheCoreMeters() throws Exception {
        UUID tenantA = TenantFixtures.newTenant();
        UUID tenantB = TenantFixtures.newTenant();
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        UUID pathId = UUID.randomUUID();
        // Gọi API với hai tenant (và một biến đường dẫn là UUID) để có chuỗi thời gian http_server_requests.
        assertThat(send(appPort, "/api/me", token(userA, tenantA), Map.of()).statusCode())
                .isEqualTo(200);
        assertThat(send(appPort, "/api/me", token(userB, tenantB), Map.of()).statusCode())
                .isEqualTo(200);
        assertThat(send(appPort, TraceProbeController.BASE_PATH + "/echo/" + pathId, token(userA, tenantA), Map.of())
                        .statusCode())
                .isEqualTo(200);

        HttpResponse<String> scrape = send(managementPort, "/actuator/prometheus", null, Map.of());

        assertThat(scrape.statusCode()).isEqualTo(200);
        assertThat(scrape.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).contains("text/plain"));
        String body = scrape.body();
        assertThat(body)
                .contains("jvm_memory_used_bytes")
                .contains("hikaricp_connections_active")
                .contains("http_server_requests_seconds_count")
                .contains("mep_outbox_events");
        // Nhãn tĩnh phân biệt target; tên hai pool ổn định cho dashboard ở infra/observability.
        assertThat(body).contains("application=\"mep-core\"").contains("role=\"worker\"");
        assertThat(body).contains("pool=\"mep-app\"").contains("pool=\"mep-reporting\"");
        // Nhãn uri là mẫu đường dẫn, không phải id thật.
        assertThat(body).contains("uri=\"" + TraceProbeController.BASE_PATH + "/echo/{id}\"");
        assertThat(body).doesNotContain(pathId.toString());
        // Không tenantId, userId hay bất cứ UUID nào lọt vào kho số liệu.
        for (UUID secret : List.of(tenantA, tenantB, userA, userB)) {
            assertThat(body).doesNotContain(secret.toString());
        }
        assertThat(UUID_PATTERN.matcher(body).find())
                .as("thân /actuator/prometheus không chứa UUID nào")
                .isFalse();
    }

    @Test
    void healthGroupsAndInfoAreServedOnTheManagementPort() throws Exception {
        HttpResponse<String> readiness = send(managementPort, "/actuator/health/readiness", null, Map.of());
        assertThat(readiness.statusCode()).isEqualTo(200);
        assertThat(readiness.body())
                .contains("\"status\":\"UP\"")
                .contains("\"db\"")
                .contains("\"dataSource\"")
                .doesNotContain("reportingDataSource");
        HttpResponse<String> liveness = send(managementPort, "/actuator/health/liveness", null, Map.of());
        assertThat(liveness.statusCode()).isEqualTo(200);
        assertThat(liveness.body()).contains("\"status\":\"UP\"").doesNotContain("\"db\"");
        assertThat(send(managementPort, "/actuator/health", null, Map.of()).statusCode())
                .isEqualTo(200);
        assertThat(send(managementPort, "/actuator/info", null, Map.of()).statusCode())
                .isEqualTo(200);
    }

    /** Readiness chỉ phụ thuộc pool chính; pool chỉ đọc không nằm trong nhóm (xem {@code ReadinessHealthGroupTest}). */
    @Test
    void readinessGroupDependsOnThePrimaryPoolOnly() {
        assertThat(healthGroups.get("readiness").isMember("db/dataSource")).isTrue();
        assertThat(healthGroups.get("readiness").isMember("db/reportingDataSource"))
                .isFalse();
        assertThat(healthGroups.get("liveness").isMember("db/dataSource")).isFalse();
    }

    // ---- (a) mọi thứ khác trên cổng quản lý là 404 ----

    @ParameterizedTest(name = "cổng quản lý {0} → 404")
    @ValueSource(
            strings = {
                "/api/me",
                "/api/test/trace-probe/echo/x",
                "/v3/api-docs",
                "/v3/api-docs/swagger-config",
                "/anything",
                "/.well-known/oauth-protected-resource",
                "/.well-known/oauth-protected-resource/api/me",
                "/actuator",
                "/actuator/env",
                "/actuator/beans",
                "/actuator/metrics",
                "/error"
            })
    void everythingElseOnTheManagementPortIsNotFound(String path) throws Exception {
        HttpResponse<String> anonymous = send(managementPort, path, null, Map.of());
        assertThat(anonymous.statusCode()).as(path).isEqualTo(404);
        assertThat(anonymous.headers().firstValue("WWW-Authenticate")).isEmpty();

        // Có token hợp lệ cũng vậy: cổng này không phục vụ API nên không có gì để token mở ra.
        HttpResponse<String> withToken =
                send(managementPort, path, token(UUID.randomUUID(), UUID.randomUUID()), Map.of());
        assertThat(withToken.statusCode()).as(path + " có token").isEqualTo(404);
    }

    @Test
    void writesOnTheManagementPortAreNotFoundToo() throws Exception {
        for (String path : List.of("/api/me", "/actuator/prometheus", "/actuator/health", "/anything")) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url(managementPort, path)))
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .header("Content-Type", "application/json")
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(path).isEqualTo(404);
        }
    }

    // ---- (a) cổng ứng dụng giữ luật bảo mật cũ (và không còn phục vụ actuator) ----

    @Test
    void applicationPortKeepsItsOwnRules() throws Exception {
        assertThat(send(appPort, "/actuator/prometheus", null, Map.of()).statusCode())
                .isEqualTo(401);
        assertThat(send(appPort, "/actuator/prometheus", token(UUID.randomUUID(), TenantFixtures.newTenant()), Map.of())
                        .statusCode())
                .isEqualTo(403);
        // Có quyền thì qua được bước bảo mật nhưng cổng ứng dụng không phục vụ actuator (chỉ cổng quản lý): 404, không
        // phải số liệu.
        UUID reader = UUID.fromString(MepWebServerContextInitializer.ACTUATOR_READER);
        HttpResponse<String> allowed =
                send(appPort, "/actuator/prometheus", token(reader, TenantFixtures.newTenant()), Map.of());
        assertThat(allowed.statusCode()).isEqualTo(404);
        assertThat(allowed.body()).doesNotContain("jvm_memory_used_bytes");

        // Health công khai ở bước bảo mật như trước (qua được), nhưng endpoint chỉ có ở cổng quản lý; info cần quyền
        // như trước.
        assertThat(send(appPort, "/actuator/health", null, Map.of()).statusCode())
                .isEqualTo(404);
        assertThat(send(appPort, "/actuator/info", null, Map.of()).statusCode()).isEqualTo(401);
        // Các đường công khai khác của cổng ứng dụng không đổi: API cần đăng nhập, metadata RFC 9728 công khai.
        assertThat(send(appPort, "/api/me", null, Map.of()).statusCode()).isEqualTo(401);
        assertThat(send(appPort, "/.well-known/oauth-protected-resource", null, Map.of())
                        .statusCode())
                .isEqualTo(200);
    }

    /**
     * Luật chọn theo cổng cục bộ của kết nối, không theo header: proxy tin cậy ({@code 127.0.0.1} trong context này) có thể đặt
     * {@code X-Forwarded-Port}, nhưng nó đổi cổng mà ứng dụng "thấy" chứ không đổi cổng kết nối thật. Header đó không biến
     * cổng ứng dụng thành cổng quản lý (mở {@code /actuator/prometheus}) hay ngược lại (mở {@code /api/**} trên cổng quản lý).
     */
    @Test
    void forwardedPortHeaderCannotSwapTheRulesOfThePorts() throws Exception {
        assertThat(send(
                                appPort,
                                "/actuator/prometheus",
                                null,
                                Map.of("X-Forwarded-Proto", "http", "X-Forwarded-Port", String.valueOf(managementPort)))
                        .statusCode())
                .isEqualTo(401);
        assertThat(send(
                                managementPort,
                                "/api/me",
                                null,
                                Map.of("X-Forwarded-Proto", "http", "X-Forwarded-Port", String.valueOf(appPort)))
                        .statusCode())
                .isEqualTo(404);
        assertThat(send(
                                managementPort,
                                "/actuator/prometheus",
                                null,
                                Map.of("X-Forwarded-Proto", "http", "X-Forwarded-Port", String.valueOf(appPort)))
                        .statusCode())
                .isEqualTo(200);
    }

    // ---- công cụ ----

    private HttpResponse<String> send(int port, String path, @Nullable String token, Map<String, String> headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request =
                HttpRequest.newBuilder(URI.create(url(port, path))).GET();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        headers.forEach(request::header);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String url(int port, String path) {
        return "http://localhost:" + port + path;
    }

    private String token(UUID user, UUID tenant) {
        return LocalJwtIssuer.sign(LocalJwtIssuer.validClaims(clock.instant(), user.toString(), tenant.toString())
                .build());
    }
}
