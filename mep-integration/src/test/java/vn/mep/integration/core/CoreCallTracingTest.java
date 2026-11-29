package vn.mep.integration.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Gateway lan truyền tracing sang lõi (M6, ADR 0019): lời gọi {@code GET /api/me} đi bằng {@code RestClient.Builder} của Spring
 * Boot nên mang header {@code traceparent} (W3C), để log của gateway và của lõi nối được bằng {@code traceId}. Gọi trong một span
 * đang chạy (như job của gateway) thì {@code traceparent} mang đúng trace-id của span đó; gọi ngoài mọi span thì vẫn có
 * {@code traceparent} hợp lệ (client observation mở trace mới). Lõi và endpoint token là máy chủ HTTP giả cục bộ; không cần Docker.
 */
@SpringBootTest
class CoreCallTracingTest {

    private static final String TRACEPARENT = "^00-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}$";
    private static final String ME_JSON = """
            {"kind":"SERVICE","name":"mep-integration","permissions":["integration.callback:write"],"grants":[]}
            """;

    private static final List<String> CORE_TRACEPARENTS = new CopyOnWriteArrayList<>();

    private static HttpServer fakeServer;

    @DynamicPropertySource
    static void fakeKeycloakAndCore(DynamicPropertyRegistry registry) throws IOException {
        fakeServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        fakeServer.createContext("/token", CoreCallTracingTest::handleToken);
        fakeServer.createContext("/api/me", CoreCallTracingTest::handleMe);
        fakeServer.start();
        String baseUrl = "http://127.0.0.1:" + fakeServer.getAddress().getPort();
        registry.add("spring.security.oauth2.client.provider.mep-core.token-uri", () -> baseUrl + "/token");
        registry.add("mep.core.base-url", () -> baseUrl);
    }

    @AfterAll
    static void stopFakeServer() {
        fakeServer.stop(0);
    }

    @Autowired
    private CoreApiClient coreApiClient;

    @Autowired
    private Tracer tracer;

    @Autowired
    private OAuth2AuthorizedClientService authorizedClients;

    @Autowired
    private ObjectProvider<SpanExporter> spanExporters;

    @BeforeEach
    void resetState() {
        CORE_TRACEPARENTS.clear();
        authorizedClients.removeAuthorizedClient("mep-core", "mep-integration");
    }

    @Test
    void callToCoreCarriesTheTraceIdOfTheCurrentSpan() {
        Span span = tracer.nextSpan().name("gateway-job").start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            coreApiClient.me();
        } finally {
            span.end();
        }

        assertThat(CORE_TRACEPARENTS).singleElement().asString().matches(TRACEPARENT);
        assertThat(CORE_TRACEPARENTS.getFirst()).contains("-" + span.context().traceId() + "-");
    }

    @Test
    void callToCoreOutsideAnySpanStillCarriesAValidTraceparent() {
        coreApiClient.me();

        assertThat(CORE_TRACEPARENTS).singleElement().asString().matches(TRACEPARENT);
    }

    /** Cấu hình mặc định không xuất span ra đâu cả (không có collector): không bộ xuất nào được dựng. */
    @Test
    void noSpanExporterIsBuiltByDefault() {
        assertThat(spanExporters.stream()).isEmpty();
    }

    private static void handleToken(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readAllBytes();
        respondJson(exchange, "{\"access_token\":\"fake-access-token\",\"token_type\":\"Bearer\",\"expires_in\":300}");
    }

    private static void handleMe(HttpExchange exchange) throws IOException {
        String traceparent = exchange.getRequestHeaders().getFirst("traceparent");
        CORE_TRACEPARENTS.add(traceparent == null ? "" : traceparent);
        respondJson(exchange, ME_JSON);
    }

    private static void respondJson(HttpExchange exchange, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
