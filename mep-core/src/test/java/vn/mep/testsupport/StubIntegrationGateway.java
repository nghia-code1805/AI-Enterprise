package vn.mep.testsupport;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * Integration-gateway và endpoint token giả của mọi context worker trong test (ADR 0049): một máy chủ HTTP loopback cho cả lượt chạy, ghi
 * lại việc nhận được và trả 202, hoặc mã do test đặt cho riêng một tenant ({@link #respond}), vì job gửi việc đi qua mọi tenant của
 * database dùng chung. Đường thật giữa hai tiến trình chứng minh ở {@code infra/docker/sales-einvoice-e2e.mjs}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class StubIntegrationGateway {

    /** Token mà endpoint token giả cấp. */
    public static final String TOKEN = "stub-worker-token";

    /** Một việc gateway giả đã nhận. */
    public record Received(UUID tenantId, String idempotencyKey, String authorization, String body) {}

    private static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
    private static final Map<UUID, Integer> STATUS = new ConcurrentHashMap<>();
    private static final HttpServer SERVER = start();

    @Bean
    DynamicPropertyRegistrar integrationGatewayProperties() {
        String base = "http://127.0.0.1:" + SERVER.getAddress().getPort();
        return registry -> {
            registry.add("mep.integration.gateway.base-url", () -> base);
            registry.add("mep.integration.gateway.token-uri", () -> base + "/token");
            registry.add("mep.integration.gateway.client-secret", () -> "stub-secret");
        };
    }

    /** Các lần gửi của một tenant, theo thứ tự. */
    public static List<Received> receivedFrom(UUID tenant) {
        return RECEIVED.stream()
                .filter(received -> received.tenantId().equals(tenant))
                .toList();
    }

    /** Từ giờ trả {@code status} cho việc của {@code tenant}. */
    public static void respond(UUID tenant, int status) {
        STATUS.put(tenant, status);
    }

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext(
                    "/token",
                    exchange -> reply(
                            exchange,
                            200,
                            "{\"access_token\":\"" + TOKEN + "\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
            server.createContext("/api/integration/jobs", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                UUID tenant = UUID.fromString(body.replaceAll("(?s).*\"tenantId\":\"([0-9a-f-]+)\".*", "$1"));
                RECEIVED.add(new Received(
                        tenant,
                        exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        body));
                reply(exchange, STATUS.getOrDefault(tenant, 202), "");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
