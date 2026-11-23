package vn.mep.integration.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.ResourceAccessException;

/**
 * Mọi lời gọi ra ngoài của gateway đều có timeout, kể cả lần xin token: token là bước đầu của mọi lời gọi sang lõi,
 * nên Keycloak (hay lõi) nhận kết nối TCP mà không bao giờ trả lời không được giữ luồng của gateway vô hạn. Hai máy chủ
 * giả ở đây chấp nhận kết nối rồi im lặng, một đóng vai endpoint token, một đóng vai lõi. Timeout đặt ngắn (1 giây)
 * qua {@code spring.http.clients.*}, cùng nguồn cấu hình với {@code application.yml}.
 */
@SpringBootTest
class CoreApiClientTimeoutTest {

    /** Trần của mỗi test: timeout đọc là 1 giây; không có timeout thì lời gọi treo và test báo hỏng sau trần này. */
    private static final Duration CEILING = Duration.ofSeconds(10);

    /** Kết nối đã chấp nhận và đang bị giữ im lặng; đóng ở {@link #stopSilentServers()} để mở khóa luồng nếu test hỏng. */
    private static final List<Socket> TOKEN_CONNECTIONS = new CopyOnWriteArrayList<>();

    private static final List<Socket> CORE_CONNECTIONS = new CopyOnWriteArrayList<>();

    private static ServerSocket silentToken;
    private static ServerSocket silentCore;

    @DynamicPropertySource
    static void silentTokenEndpointAndCore(DynamicPropertyRegistry registry) throws IOException {
        silentToken = startSilentServer(TOKEN_CONNECTIONS);
        silentCore = startSilentServer(CORE_CONNECTIONS);
        registry.add(
                "spring.security.oauth2.client.provider.mep-core.token-uri",
                () -> "http://127.0.0.1:" + silentToken.getLocalPort() + "/token");
        registry.add("mep.core.base-url", () -> "http://127.0.0.1:" + silentCore.getLocalPort());
        registry.add("spring.http.clients.connect-timeout", () -> "1s");
        registry.add("spring.http.clients.read-timeout", () -> "1s");
    }

    @AfterAll
    static void stopSilentServers() throws IOException {
        silentToken.close();
        silentCore.close();
        for (Socket connection : TOKEN_CONNECTIONS) {
            connection.close();
        }
        for (Socket connection : CORE_CONNECTIONS) {
            connection.close();
        }
    }

    @Autowired
    private CoreApiClient coreApiClient;

    @Autowired
    private OAuth2AuthorizedClientService authorizedClients;

    @Autowired
    private ClientRegistrationRepository clientRegistrations;

    @BeforeEach
    void withoutStoredToken() {
        authorizedClients.removeAuthorizedClient("mep-core", "mep-integration");
    }

    @Test
    void tokenEndpointThatNeverAnswersFailsWithinReadTimeout() {
        assertTimeoutPreemptively(
                CEILING,
                () -> assertThatThrownBy(coreApiClient::me)
                        .isInstanceOfSatisfying(
                                OAuth2AuthorizationException.class,
                                e -> assertThat(e.getError().getErrorCode()).isEqualTo("invalid_token_response"))
                        .hasRootCauseInstanceOf(IOException.class));

        assertThat(TOKEN_CONNECTIONS).as("endpoint token giả đã nhận kết nối").isNotEmpty();
        assertThat(CORE_CONNECTIONS).as("không có token thì không gọi lõi").isEmpty();
    }

    @Test
    void coreThatNeverAnswersFailsWithinReadTimeout() {
        storeValidToken();

        assertTimeoutPreemptively(
                CEILING,
                () -> assertThatThrownBy(coreApiClient::me)
                        .isInstanceOf(ResourceAccessException.class)
                        .hasRootCauseInstanceOf(IOException.class));

        assertThat(CORE_CONNECTIONS).as("lõi giả đã nhận kết nối").isNotEmpty();
    }

    /** Đặt sẵn token còn hạn (hạn cố định xa trong tương lai) để lời gọi đi thẳng sang lõi, không xin token. */
    private void storeValidToken() {
        OAuth2AccessToken token = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER,
                "stored-token",
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2999-01-01T00:00:00Z"));
        OAuth2AuthorizedClient client = new OAuth2AuthorizedClient(
                clientRegistrations.findByRegistrationId("mep-core"), "mep-integration", token);
        authorizedClients.saveAuthorizedClient(
                client,
                OAuth2AuthorizeRequest.withClientRegistrationId("mep-core")
                        .principal("mep-integration")
                        .build()
                        .getPrincipal());
    }

    private static ServerSocket startSilentServer(List<Socket> connections) throws IOException {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread acceptor =
                new Thread(() -> acceptAndStaySilent(server, connections), "silent-server-" + server.getLocalPort());
        acceptor.setDaemon(true);
        acceptor.start();
        return server;
    }

    private static void acceptAndStaySilent(ServerSocket server, List<Socket> connections) {
        while (!server.isClosed()) {
            try {
                connections.add(server.accept());
            } catch (IOException e) {
                return;
            }
        }
    }
}
