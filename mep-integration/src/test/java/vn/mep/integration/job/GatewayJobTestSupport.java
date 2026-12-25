package vn.mep.integration.job;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.json.JsonMapper;

/**
 * Nền chung của test các loại việc: PostgreSQL thật (role và database do {@code infra/db/init/04-gateway.sql} tạo), lõi giả ghi lại những gì
 * nhận được, và đồng hồ chỉnh được.
 */
@Testcontainers(disabledWithoutDocker = true)
@Import(GatewayJobTestSupport.ClockConfiguration.class)
public abstract class GatewayJobTestSupport {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("..", "infra", "db", "init", "04-gateway.sql")
                            .toAbsolutePath()
                            .normalize()),
                    "/docker-entrypoint-initdb.d/04-gateway.sql");

    private static final Instant START = Instant.parse("2026-06-15T03:00:00Z");
    protected static final List<String> CORE_CALLS = new CopyOnWriteArrayList<>();
    protected static final AtomicInteger CORE_STATUS = new AtomicInteger(204);
    protected static final AtomicReference<Instant> NOW = new AtomicReference<>(START);
    private static final HttpServer CORE = startCore();

    @DynamicPropertySource
    static void gatewayProperties(DynamicPropertyRegistry registry) {
        String core = "http://127.0.0.1:" + CORE.getAddress().getPort();
        registry.add(
                "spring.datasource.url", () -> POSTGRES.getJdbcUrl().replaceAll("/[^/?]+(\\?|$)", "/mep_gateway$1"));
        registry.add("mep.core.base-url", () -> core);
        registry.add("spring.security.oauth2.client.provider.mep-core.token-uri", () -> core + "/token");
    }

    /** Đồng hồ của test. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class ClockConfiguration {

        @Bean
        @Primary
        Clock testClock() {
            return new Clock() {
                @Override
                public ZoneId getZone() {
                    return ZoneId.of("Asia/Ho_Chi_Minh");
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    return NOW.get();
                }
            };
        }
    }

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JsonMapper json;

    @BeforeEach
    void resetCore() {
        CORE_CALLS.clear();
        CORE_STATUS.set(204);
        NOW.set(START);
    }

    protected static org.springframework.test.web.servlet.request.RequestPostProcessor worker() {
        return jwt().authorities(new SimpleGrantedAuthority("integration.job:submit"));
    }

    private static HttpServer startCore() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/token", exchange -> {
                byte[] token = "{\"access_token\":\"t\",\"token_type\":\"Bearer\",\"expires_in\":300}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, token.length);
                exchange.getResponseBody().write(token);
                exchange.close();
            });
            server.createContext("/api/integration/jobs/", exchange -> {
                CORE_CALLS.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.sendResponseHeaders(CORE_STATUS.get(), -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
