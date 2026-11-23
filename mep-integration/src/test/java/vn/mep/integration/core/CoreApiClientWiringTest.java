package vn.mep.integration.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import vn.mep.contracts.security.MeResponse;
import vn.mep.contracts.security.PrincipalKind;

/**
 * Đường đi thật của token trong gateway, không cần Keycloak: cấu hình {@code application.yml} dựng đúng registration
 * {@code mep-core}, và {@link CoreApiClient} lấy token client credentials từ một endpoint token giả (máy chủ HTTP cục
 * bộ), đính vào request gọi lõi, rồi dùng lại token khi còn hạn. Lõi cũng là máy chủ giả: chỉ ghi lại header
 * {@code Authorization} nhận được.
 */
@SpringBootTest
class CoreApiClientWiringTest {

    private static final String CLIENT_SECRET = "wiring-test-secret";
    private static final String ME_JSON = """
            {"kind":"SERVICE","name":"mep-integration","permissions":["integration.callback:write"],"grants":[]}
            """;

    private static final List<String> TOKEN_REQUEST_AUTHORIZATIONS = new CopyOnWriteArrayList<>();
    private static final List<String> TOKEN_REQUEST_BODIES = new CopyOnWriteArrayList<>();
    private static final List<String> CORE_REQUEST_AUTHORIZATIONS = new CopyOnWriteArrayList<>();

    /** Mã trạng thái lõi giả trả cho {@code GET /api/me}. */
    private static final AtomicInteger CORE_STATUS = new AtomicInteger(200);

    /** Mã trạng thái endpoint token giả trả về: 200 cấp token, 400 trả lỗi OAuth2 {@code invalid_scope} (RFC 6749 mục 5.2). */
    private static final AtomicInteger TOKEN_STATUS = new AtomicInteger(200);

    private static HttpServer fakeServer;

    @DynamicPropertySource
    static void fakeKeycloakAndCore(DynamicPropertyRegistry registry) throws IOException {
        fakeServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        fakeServer.createContext("/token", CoreApiClientWiringTest::handleToken);
        fakeServer.createContext("/api/me", CoreApiClientWiringTest::handleMe);
        fakeServer.start();
        String baseUrl = "http://127.0.0.1:" + fakeServer.getAddress().getPort();
        registry.add("spring.security.oauth2.client.provider.mep-core.token-uri", () -> baseUrl + "/token");
        registry.add("spring.security.oauth2.client.registration.mep-core.client-secret", () -> CLIENT_SECRET);
        registry.add("mep.core.base-url", () -> baseUrl);
    }

    @AfterAll
    static void stopFakeServer() {
        fakeServer.stop(0);
    }

    @Autowired
    private CoreApiClient coreApiClient;

    @Autowired
    private ClientRegistrationRepository clientRegistrations;

    @Autowired
    private OAuth2AuthorizedClientService authorizedClients;

    @Autowired
    private Environment environment;

    /** Context được dùng chung giữa các test: mỗi test bắt đầu không có token lưu và không có request nào được ghi. */
    @BeforeEach
    void resetState() {
        TOKEN_REQUEST_AUTHORIZATIONS.clear();
        TOKEN_REQUEST_BODIES.clear();
        CORE_REQUEST_AUTHORIZATIONS.clear();
        TOKEN_STATUS.set(200);
        CORE_STATUS.set(200);
        authorizedClients.removeAuthorizedClient("mep-core", "mep-integration");
    }

    @Test
    void registrationUsesClientCredentialsWithBasicAuthentication() {
        ClientRegistration registration = clientRegistrations.findByRegistrationId("mep-core");

        assertThat(registration).isNotNull();
        assertThat(registration.getClientId()).isEqualTo("mep-integration");
        assertThat(registration.getAuthorizationGrantType()).isEqualTo(AuthorizationGrantType.CLIENT_CREDENTIALS);
        assertThat(registration.getClientAuthenticationMethod())
                .isEqualTo(ClientAuthenticationMethod.CLIENT_SECRET_BASIC);
        assertThat(registration.getProviderDetails().getTokenUri()).endsWith("/token");
    }

    /** Timeout của {@code application.yml} nằm ở khóa Spring Boot 4 thật sự đọc (xem {@link CoreApiClientTimeoutTest}). */
    @Test
    void applicationYmlSetsHttpClientTimeoutsWithKeysBootHonors() {
        assertThat(environment.getProperty("spring.http.clients.connect-timeout"))
                .isEqualTo("5s");
        assertThat(environment.getProperty("spring.http.clients.read-timeout")).isEqualTo("15s");
    }

    @Test
    void meFetchesClientCredentialsTokenOnceAndReusesItWhileValid() {
        MeResponse first = coreApiClient.me();
        MeResponse second = coreApiClient.me();

        assertThat(first.kind()).isEqualTo(PrincipalKind.SERVICE);
        assertThat(second.permissions()).containsExactly("integration.callback:write");
        assertThat(TOKEN_REQUEST_BODIES).singleElement().asString().contains("grant_type=client_credentials");
        assertThat(TOKEN_REQUEST_AUTHORIZATIONS)
                .containsExactly("Basic "
                        + Base64.getEncoder()
                                .encodeToString(("mep-integration:" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8)));
        assertThat(CORE_REQUEST_AUTHORIZATIONS)
                .containsExactly("Bearer fake-access-token-1", "Bearer fake-access-token-1");
    }

    /** Lõi từ chối token (thu hồi, Keycloak đổi khóa): token đã lưu bị bỏ, lần gọi sau xin token mới. */
    @Test
    void tokenRejectedByCoreIsDroppedSoNextCallFetchesNewOne() {
        coreApiClient.me();
        CORE_STATUS.set(401);
        assertThatThrownBy(coreApiClient::me).isInstanceOf(HttpClientErrorException.Unauthorized.class);
        CORE_STATUS.set(200);
        coreApiClient.me();

        assertThat(TOKEN_REQUEST_BODIES).hasSize(2);
        assertThat(CORE_REQUEST_AUTHORIZATIONS)
                .containsExactly(
                        "Bearer fake-access-token-1", "Bearer fake-access-token-1", "Bearer fake-access-token-2");
    }

    /**
     * Endpoint token trả lỗi OAuth2 chuẩn (400 kèm JSON {@code error}, RFC 6749 mục 5.2): client token chạy trên
     * {@code RestClient} riêng của gateway vẫn dịch thành {@code OAuth2AuthorizationException} mang đúng mã lỗi, tức vẫn giữ
     * converter và error handler của Spring Security. Lỗi khác 400 (như 401) do Spring Security bọc thành {@code invalid_token_response}.
     */
    @Test
    void tokenEndpointErrorResponseMapsToOAuth2AuthorizationException() {
        TOKEN_STATUS.set(400);

        assertThatThrownBy(coreApiClient::me)
                .isInstanceOfSatisfying(
                        OAuth2AuthorizationException.class,
                        e -> assertThat(e.getError().getErrorCode()).isEqualTo("invalid_scope"));

        assertThat(CORE_REQUEST_AUTHORIZATIONS)
                .as("không có token thì không gọi lõi")
                .isEmpty();
    }

    private static void handleToken(HttpExchange exchange) throws IOException {
        TOKEN_REQUEST_AUTHORIZATIONS.add(exchange.getRequestHeaders().getFirst("Authorization"));
        TOKEN_REQUEST_BODIES.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        if (TOKEN_STATUS.get() == 400) {
            respondJson(exchange, 400, "{\"error\":\"invalid_scope\",\"error_description\":\"scope sai\"}");
            return;
        }
        // Mỗi lần cấp một token khác nhau (đánh số theo số lần xin) để biết request nào dùng token nào.
        respondJson(
                exchange,
                200,
                "{\"access_token\":\"fake-access-token-" + TOKEN_REQUEST_BODIES.size()
                        + "\",\"token_type\":\"Bearer\",\"expires_in\":300}");
    }

    private static void handleMe(HttpExchange exchange) throws IOException {
        CORE_REQUEST_AUTHORIZATIONS.add(exchange.getRequestHeaders().getFirst("Authorization"));
        if (CORE_STATUS.get() == 401) {
            exchange.getResponseHeaders().add("WWW-Authenticate", "Bearer error=\"invalid_token\"");
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
            return;
        }
        respondJson(exchange, 200, ME_JSON);
    }

    private static void respondJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
