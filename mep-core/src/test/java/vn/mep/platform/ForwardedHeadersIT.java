package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepWebServerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.security.LocalJwtIssuer;
import vn.mep.testsupport.web.ApiRequests;
import vn.mep.testsupport.web.TraceProbeController;

/**
 * Lõi chạy sau proxy (M6): {@code server.forward-headers-strategy=native} chỉ tin {@code X-Forwarded-*} từ proxy khai ở
 * {@code server.tomcat.remoteip.internal-proxies}; header từ bất kỳ nguồn nào khác bị bỏ, nên client không tự đặt được
 * địa chỉ ghi vào {@code plt.audit_log.client_ip} hay {@code resource} của metadata RFC 9728.
 * <p>
 * <b>Cách dựng hai kịch bản trên một context.</b> Annotation {@link MepWebServerIntegrationTest} đặt danh sách proxy tin cậy
 * là đúng {@code 127.0.0.1} (và IPv6 loopback). Proxy tin cậy là client nối từ {@code 127.0.0.1}; proxy không tin cậy là client nối
 * từ {@code 127.0.0.2}: cả {@code 127.0.0.0/8} là loopback nên máy nào cũng nối được, và {@code HttpClient.Builder.localAddress}
 * chọn địa chỉ nguồn, nên Tomcat thấy {@code getRemoteAddr()} khác nhau mà không cần context thứ hai hay mạng LAN
 * (mỗi context giữ một pool kết nối). Test đầu tiên của nhóm không tin cậy kiểm chính điều đó: không có header nào mà
 * {@code client_ip} ra {@code 127.0.0.2}.
 * <p>
 * Địa chỉ client đọc ở {@code plt.audit_log} của một thực thể mà request ghi (probe của {@code TraceIdPropagationIT}), tức đúng
 * giá trị {@code AuditOriginFilter} lấy từ {@code request.getRemoteAddr()}.
 */
@MepWebServerIntegrationTest
class ForwardedHeadersIT {

    private static final String PROBE = TraceProbeController.BASE_PATH;
    private static final String METADATA = "/.well-known/oauth-protected-resource";
    private static final InetAddress TRUSTED_PEER = loopback(1);
    private static final InetAddress UNTRUSTED_PEER = loopback(2);

    @LocalServerPort
    int port;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    private final UUID tenant = TenantFixtures.newTenant();
    private final UUID user = UUID.randomUUID();

    // ---- proxy tin cậy (127.0.0.1) ----

    @Test
    void trustedProxyForwardedForBecomesTheClientAddress() throws Exception {
        assertThat(clientIpOfWrite(TRUSTED_PEER, Map.of("X-Forwarded-For", "203.0.113.7")))
                .isEqualTo("203.0.113.7");
    }

    @Test
    void trustedProxyWithoutHeaderRecordsTheConnectionAddress() throws Exception {
        assertThat(clientIpOfWrite(TRUSTED_PEER, Map.of())).isEqualTo("127.0.0.1");
    }

    @Test
    void multiHopChainTakesTheAddressTheTrustedProxySawNotWhatTheClientPrepended() throws Exception {
        // Client tự thêm 6.6.6.6 ở đầu, proxy tin cậy nối địa chỉ nó thấy (203.0.113.7) vào cuối: lấy từ phải sang.
        assertThat(clientIpOfWrite(TRUSTED_PEER, Map.of("X-Forwarded-For", "6.6.6.6, 203.0.113.7")))
                .isEqualTo("203.0.113.7");
    }

    @Test
    void trustedProxyHopsAreSkippedWhenWalkingTheChain() throws Exception {
        assertThat(clientIpOfWrite(TRUSTED_PEER, Map.of("X-Forwarded-For", "203.0.113.7, 127.0.0.1")))
                .isEqualTo("203.0.113.7");
    }

    @Test
    void ipv6ClientAddressIsKept() throws Exception {
        assertThat(clientIpOfWrite(TRUSTED_PEER, Map.of("X-Forwarded-For", "2001:db8::1")))
                .isEqualTo("2001:db8::1");
    }

    @Test
    void garbageForwardedForIsDroppedNotWrittenToTheLog() throws Exception {
        for (String garbage :
                new String[] {"not-an-ip", "unknown", "1.2.3.4'; drop table plt.audit_log; --", "999.1.1.1"}) {
            assertThat(clientIpOfWrite(TRUSTED_PEER, Map.of("X-Forwarded-For", garbage)))
                    .as(garbage)
                    .isNull();
        }
    }

    @Test
    void trustedProxyForwardedProtoAndHostShapeTheMetadataResource() throws Exception {
        HttpResponse<String> response =
                metadata(TRUSTED_PEER, Map.of("X-Forwarded-Proto", "https", "X-Forwarded-Host", "api.mep.example"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.body(), "$.resource")).startsWith("https://api.mep.example");
        assertThat((String) JsonPath.read(response.body(), "$.resource")).doesNotContain("127.0.0.1");
    }

    @Test
    void metadataWithoutForwardedHeadersUsesTheRealHost() throws Exception {
        HttpResponse<String> response = metadata(TRUSTED_PEER, Map.of());

        assertThat((String) JsonPath.read(response.body(), "$.resource")).startsWith("http://127.0.0.1:" + port);
    }

    // ---- proxy không tin cậy (127.0.0.2) ----

    @Test
    void untrustedPeerWithoutHeaderIsSeenAs127_0_0_2() throws Exception {
        // Điều kiện của cả nhóm: Tomcat thật sự thấy một địa chỉ nguồn khác với danh sách tin cậy.
        assertThat(clientIpOfWrite(UNTRUSTED_PEER, Map.of())).isEqualTo("127.0.0.2");
    }

    @Test
    void untrustedPeerCannotSetTheClientAddress() throws Exception {
        assertThat(clientIpOfWrite(UNTRUSTED_PEER, Map.of("X-Forwarded-For", "203.0.113.7")))
                .isEqualTo("127.0.0.2");
        assertThat(clientIpOfWrite(UNTRUSTED_PEER, Map.of("X-Forwarded-For", "6.6.6.6, 203.0.113.7, 127.0.0.1")))
                .isEqualTo("127.0.0.2");
    }

    @Test
    void untrustedPeerCannotChangeTheMetadataResource() throws Exception {
        Map<String, String> spoof = new LinkedHashMap<>();
        spoof.put("X-Forwarded-Proto", "https");
        spoof.put("X-Forwarded-Host", "evil.example");
        spoof.put("X-Forwarded-Port", "9999");
        spoof.put("X-Forwarded-For", "203.0.113.7");

        HttpResponse<String> response = metadata(UNTRUSTED_PEER, spoof);

        assertThat(response.statusCode()).isEqualTo(200);
        String resource = JsonPath.read(response.body(), "$.resource");
        assertThat(resource).startsWith("http://127.0.0.1:" + port);
        assertThat(resource)
                .doesNotContain("evil.example")
                .doesNotContain("9999")
                .doesNotStartWith("https");
    }

    // ---- công cụ ----

    /** {@code POST} probe từ địa chỉ nguồn {@code peer} rồi đọc {@code client_ip} của dòng nhật ký của thực thể vừa ghi. */
    private @Nullable String clientIpOfWrite(InetAddress peer, Map<String, String> headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(
                        url(PROBE + "?marker=" + UUID.randomUUID().toString().replace("-", ""))))
                .header("Authorization", "Bearer " + token())
                .header("Content-Type", "application/json")
                .header(ApiRequests.IDEMPOTENCY_KEY, ApiRequests.newIdempotencyKey())
                .POST(HttpRequest.BodyPublishers.ofString("{}"));
        headers.forEach(request::header);
        HttpResponse<String> response = send(peer, request.build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        UUID entityId = UUID.fromString(JsonPath.read(response.body(), "$.entityId"));
        return inTenant(() -> jdbc.sql("select host(client_ip) from plt.audit_log where entity_id = :id")
                .param("id", entityId)
                .query((rs, row) -> rs.getString(1))
                .list()
                .getFirst());
    }

    private HttpResponse<String> metadata(InetAddress peer, Map<String, String> headers) throws Exception {
        HttpRequest.Builder request =
                HttpRequest.newBuilder(URI.create(url(METADATA))).GET();
        headers.forEach(request::header);
        return send(peer, request.build());
    }

    private static HttpResponse<String> send(InetAddress peer, HttpRequest request)
            throws IOException, InterruptedException {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .localAddress(peer)
                .build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } finally {
            http.close();
        }
    }

    private String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    private String token() {
        return LocalJwtIssuer.sign(LocalJwtIssuer.validClaims(clock.instant(), user.toString(), tenant.toString())
                .build());
    }

    private <T> @Nullable T inTenant(Supplier<@Nullable T> query) {
        return TenantContext.callAs(tenant, user, () -> tx.execute(status -> query.get()));
    }

    private static InetAddress loopback(int last) {
        try {
            return InetAddress.getByAddress(new byte[] {127, 0, 0, (byte) last});
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
