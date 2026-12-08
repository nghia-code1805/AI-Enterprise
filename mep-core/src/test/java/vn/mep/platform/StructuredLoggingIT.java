package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.testsupport.MepWebServerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.security.LocalJwtIssuer;
import vn.mep.testsupport.web.ApiRequests;
import vn.mep.testsupport.web.TraceProbeController;

/**
 * Log của lõi ra console dưới dạng JSON một dòng (M6, ADR 0019), đọc trên chính console của máy chủ thật: mọi dòng ghi trong lúc
 * xử lý một request là một đối tượng JSON hợp lệ (không lẫn dòng văn bản), có thời điểm ISO-8601, và mang {@code traceId} của
 * request cùng {@code tenantId}/{@code userId} đúng với token. Request chưa đăng nhập (401) có {@code traceId} nhưng không có
 * {@code tenantId}/{@code userId}. Log {@code ERROR} có stack trace là một chuỗi trong một trường, không vỡ thành nhiều dòng.
 * <p>
 * Định dạng ({@code logging.structured.format.console}) là cấu hình thật của {@code application.yml}, không đặt riêng cho
 * test. Test dùng máy chủ web thật chung context với các test khác ({@link MepWebServerIntegrationTest}).
 */
@MepWebServerIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class StructuredLoggingIT {

    private static final String TRACE_ID_PATTERN = "^[0-9a-f]{32}$";
    private static final String PROBE = TraceProbeController.BASE_PATH;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    MutableClock clock;

    private final HttpClient http =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final UUID tenant = TenantFixtures.newTenant();
    private final UUID user = UUID.randomUUID();

    @Test
    void requestLogLinesAreOneLineJsonWithTraceTenantAndUser(CapturedOutput output) throws Exception {
        String marker = marker();

        HttpResponse<String> response = send(post(PROBE + "?marker=" + marker, token()));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        String traceId = JSON.readTree(response.body()).path("requestTraceId").asString();
        JsonNode line = lineWithMessage(output, "Trace probe đã ghi " + marker);

        assertThat(field(line, "traceId")).isEqualTo(traceId).matches(TRACE_ID_PATTERN);
        assertThat(field(line, "tenantId")).isEqualTo(tenant.toString());
        assertThat(field(line, "userId")).isEqualTo(user.toString());
        // Thời điểm ISO-8601 có múi giờ, đọc lại được.
        assertThat(OffsetDateTime.parse(line.path("@timestamp").asString())).isNotNull();
        assertThat(level(line)).isEqualTo("INFO");
    }

    @Test
    void everyLineWrittenDuringTheRequestIsValidJson(CapturedOutput output) throws Exception {
        String marker = marker();
        int before = lines(output).size();

        send(post(PROBE + "?marker=" + marker, token()));
        send(get(PROBE + "/khong-co", token()));

        List<String> written = lines(output).subList(before, lines(output).size());
        assertThat(written).isNotEmpty();
        assertThat(written)
                .allSatisfy(text -> assertThat(text)
                        .as("dòng log phải là JSON một dòng: %s", text)
                        .startsWith("{")
                        .endsWith("}"));
        written.forEach(text -> assertThat(JSON.readTree(text).isObject()).isTrue());
    }

    @Test
    void errorLogHasStackTraceAsASingleStringOnOneLine(CapturedOutput output) throws Exception {
        String marker = marker();

        HttpResponse<String> response = send(get(PROBE + "/fail?marker=" + marker, token()));

        assertThat(response.statusCode()).isEqualTo(500);
        String traceId = JSON.readTree(response.body()).path("traceId").asString();
        JsonNode error = lines(output).stream()
                .map(StructuredLoggingIT::parse)
                .filter(node -> "ERROR".equals(level(node)))
                .filter(node -> node.path("message").asString().contains(traceId))
                .findFirst()
                .orElseThrow();

        assertThat(field(error, "traceId")).isEqualTo(traceId);
        assertThat(field(error, "tenantId")).isEqualTo(tenant.toString());
        JsonNode stack = error.path("error").path("stack_trace");
        assertThat(stack.isString()).as("stack trace là chuỗi: %s", error).isTrue();
        assertThat(stack.asString()).contains("IllegalStateException").contains("lỗi thử " + marker);
        // Mỗi sự kiện đúng một dòng: dòng của sự kiện ERROR này không bị cắt ở các dấu xuống dòng của stack.
        assertThat(lines(output).stream().filter(text -> text.contains("lỗi thử " + marker)))
                .allSatisfy(text -> assertThat(text).startsWith("{").endsWith("}"));
    }

    /**
     * Token ký đúng nhưng {@code tenant_id} không phải UUID: lõi từ chối (401) và ghi một dòng {@code WARN} từ chuỗi bảo mật,
     * trước khi có người dùng nào được xác thực. Dòng đó có {@code traceId} của request, không có {@code tenantId}/{@code userId}.
     */
    @Test
    void rejectedTokenLogsTraceIdButNoTenantOrUser(CapturedOutput output) throws Exception {
        String traceId = UUID.randomUUID().toString().replace("-", "");
        String badToken =
                LocalJwtIssuer.sign(LocalJwtIssuer.validClaims(clock.instant(), user.toString(), "khong-phai-uuid")
                        .build());

        HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(url("/api/me")))
                .header("Authorization", "Bearer " + badToken)
                .header("traceparent", "00-" + traceId + "-b7ad6b7169203331-01")
                .GET()
                .build());

        assertThat(response.statusCode()).isEqualTo(401);
        List<JsonNode> own = lines(output).stream()
                .map(StructuredLoggingIT::parse)
                .filter(node -> traceId.equals(field(node, "traceId")))
                .toList();
        assertThat(own).as("dòng log của request bị 401").isNotEmpty();
        assertThat(own).allSatisfy(node -> {
            assertThat(field(node, "tenantId")).isNull();
            assertThat(field(node, "userId")).isNull();
        });
        assertThat(own).anySatisfy(node -> assertThat(level(node)).isEqualTo("WARN"));
    }

    // ---- công cụ ----

    private static List<String> lines(CapturedOutput output) {
        List<String> result = new ArrayList<>();
        for (String text : (output.getOut() + output.getErr()).split("\\R")) {
            if (!text.isBlank()) {
                result.add(text);
            }
        }
        return result;
    }

    /** ECS lồng {@code log.level} thành {@code {"log":{"level":…}}}. */
    private static String level(JsonNode line) {
        return line.path("log").path("level").asString();
    }

    private static JsonNode parse(String text) {
        return JSON.readTree(text);
    }

    /** Dòng log (đã là JSON) có {@code message} đúng bằng {@code message}. */
    private static JsonNode lineWithMessage(CapturedOutput output, String message) {
        List<JsonNode> matches = lines(output).stream()
                .map(StructuredLoggingIT::parse)
                .filter(node -> message.equals(node.path("message").asString()))
                .toList();
        assertThat(matches).as("dòng log %s", message).hasSize(1);
        return matches.getFirst();
    }

    /** Giá trị trường của dòng log, {@code null} nếu không có. */
    private static @Nullable String field(JsonNode line, String name) {
        JsonNode value = line.get(name);
        return value == null || value.isNull() ? null : value.asString();
    }

    private HttpRequest post(String path, String token) {
        return HttpRequest.newBuilder(URI.create(url(path)))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header(ApiRequests.IDEMPOTENCY_KEY, ApiRequests.newIdempotencyKey())
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
    }

    private HttpRequest get(String path, String token) {
        return HttpRequest.newBuilder(URI.create(url(path)))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private String token() {
        return LocalJwtIssuer.sign(LocalJwtIssuer.validClaims(clock.instant(), user.toString(), tenant.toString())
                .build());
    }

    private static String marker() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
