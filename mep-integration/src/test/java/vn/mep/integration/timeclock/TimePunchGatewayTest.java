package vn.mep.integration.timeclock;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Đường máy chấm công gửi lượt quẹt (ADR 0062, thiết kế GĐ 5 lát 3 mục 3.2) qua cổng HTTP thật, với lõi giả: MockMvc không cho thấy trang lỗi
 * của máy chủ, mà đường này mở ra ngoài.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class TimePunchGatewayTest {

    private static final String KEY = "k".repeat(43);
    private static final String KEY_SHA256 = "a0484a6185b324e2f355194f334482fc79194cd805185155ddcf6804fdb9090a";
    private static final String ONE = "{\"cardNo\":\"0001-SECRET\",\"punchedAt\":\"2027-01-04T07:55:00+07:00\"}";
    private static final List<String> CORE_CALLS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger CORE_STATUS = new AtomicInteger(200);
    private static final HttpServer CORE = startCore();

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void core(DynamicPropertyRegistry registry) {
        String core = "http://127.0.0.1:" + CORE.getAddress().getPort();
        registry.add("mep.core.base-url", () -> core);
        registry.add("spring.security.oauth2.client.provider.mep-core.token-uri", () -> core + "/token");
    }

    @BeforeEach
    void reset() {
        CORE_CALLS.clear();
        CORE_STATUS.set(200);
    }

    @Test
    void punchesGoStraightToTheCore() {
        HttpResponse<String> reply = send(KEY, "{\"punches\":[" + ONE + "]}");
        assertThat(reply.statusCode()).isEqualTo(200);
        assertThat(reply.body()).isEqualTo("{\"accepted\":1,\"duplicates\":0,\"rejected\":0}");
        assertThat(CORE_CALLS)
                .containsExactly("{\"deviceKeySha256\":\"" + KEY_SHA256
                        + "\",\"punches\":[{\"cardNo\":\"0001-SECRET\",\"punchedAt\":\"2027-01-04T00:55:00Z\"}]}");
    }

    @Test
    void aMalformedKeyNeverReachesTheCore() {
        for (String key : new @Nullable String[] {null, "ngan", KEY + "k", "k".repeat(42) + "!"}) {
            assertThat(send(key, "{\"punches\":[]}").statusCode())
                    .as(String.valueOf(key))
                    .isEqualTo(401);
        }
        assertThat(CORE_CALLS).isEmpty();
        CORE_STATUS.set(422);
        assertThat(send(KEY, "{\"punches\":[]}").statusCode())
                .as("lõi không biết khóa này")
                .isEqualTo(401);
    }

    @Test
    void anythingButCardAndTimeIsRefusedWithoutEchoingIt(CapturedOutput output) {
        List<String> bodies = List.of(
                "{\"punches\":[" + ONE.replace("}", ",\"fingerprint\":\"Rk1SMAEC\"}") + "]}",
                "{\"fingerprint\":\"Rk1SMAEC\",\"punches\":[]}",
                "{\"punches\":[{\"cardNo\":1,\"punchedAt\":\"2027-01-04T07:55:00+07:00\"}]}",
                "{\"punches\":[{\"cardNo\":\"0001-SECRET\",\"punchedAt\":\"2027-01-04T07:55:00\"}]}",
                "{\"punches\":[{\"cardNo\":\"0001-SECRET\",\"punchedAt\":1799000000}]}",
                "{\"punches\":[{\"cardNo\":\"0001-SECRET\"}]}",
                "{\"punches\":[null]}",
                "{\"punches\":null}",
                "null",
                "",
                "Rk1SMAEC");
        for (String body : bodies) {
            HttpResponse<String> reply = send(KEY, body);
            assertThat(reply.statusCode()).as(body).isEqualTo(400);
            assertThat(reply.body()).contains("\"error\"").doesNotContain("Rk1SMAEC", "SECRET", "fingerprint");
        }
        assertThat(CORE_CALLS).isEmpty();
        assertThat(output.getAll()).doesNotContain("Rk1SMAEC", "0001-SECRET", KEY, KEY_SHA256);
    }

    @Test
    void sizeIsLimited() {
        String many = IntStream.rangeClosed(0, 1000).mapToObj(i -> ONE).collect(Collectors.joining(","));
        assertThat(send(KEY, "{\"punches\":[" + many + "]}").statusCode()).isEqualTo(400);
        String huge = "{\"punches\":[]" + " ".repeat(256 * 1024) + "}";
        assertThat(send(KEY, huge).statusCode()).isEqualTo(413);
        assertThat(send(
                                KEY,
                                HttpRequest.BodyPublishers.ofInputStream(
                                        () -> new ByteArrayInputStream(huge.getBytes(StandardCharsets.UTF_8))))
                        .statusCode())
                .as("không khai Content-Length")
                .isEqualTo(413);
        assertThat(CORE_CALLS).isEmpty();
    }

    @Test
    void theDeviceKeepsItsPunchesUntilTheCoreHasThem(CapturedOutput output) {
        for (int status : new int[] {400, 403, 404, 500, 503}) {
            CORE_STATUS.set(status);
            HttpResponse<String> reply = send(KEY, "{\"punches\":[" + ONE + "]}");
            assertThat(reply.statusCode()).as("lõi trả " + status).isEqualTo(503);
            assertThat(reply.headers().firstValue("Retry-After")).contains("30");
        }
        assertThat(output.getAll()).contains("lõi trả 500").doesNotContain("0001-SECRET", KEY, KEY_SHA256);
        CORE_STATUS.set(200);
        assertThat(send(KEY, "{\"punches\":[" + ONE + "]}").statusCode()).isEqualTo(200);
    }

    @Test
    void onlyThisOnePathIsOpen() throws Exception {
        String base = "http://127.0.0.1:" + port;
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (String path : List.of("/api/timeclock/punches", "/api/timeclock", "/error")) {
                assertThat(client.send(
                                        HttpRequest.newBuilder(URI.create(base + path))
                                                .build(),
                                        HttpResponse.BodyHandlers.ofString())
                                .statusCode())
                        .as("GET " + path)
                        .isEqualTo(403);
            }
        }
    }

    private HttpResponse<String> send(@Nullable String key, String body) {
        return send(key, HttpRequest.BodyPublishers.ofString(body));
    }

    private HttpResponse<String> send(@Nullable String key, HttpRequest.BodyPublisher body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/api/timeclock/punches"))
                .version(HttpClient.Version.HTTP_1_1)
                .header("Content-Type", "application/json")
                .POST(body);
        if (key != null) {
            request.header("X-Device-Key", key);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer startCore() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext(
                    "/token",
                    exchange -> reply(
                            exchange, 200, "{\"access_token\":\"t\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
            server.createContext("/api/integration/time-punches", exchange -> {
                CORE_CALLS.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                reply(exchange, CORE_STATUS.get(), "{\"accepted\":1,\"duplicates\":0,\"rejected\":0}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] content = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, content.length);
        exchange.getResponseBody().write(content);
        exchange.close();
    }
}
