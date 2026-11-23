package vn.mep.testsupport.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;

/**
 * Nơi cấp JWT giả cho test: cặp khóa RSA sinh trong bộ nhớ và một máy chủ HTTP nhỏ trên cổng ngẫu nhiên phục vụ
 * khóa công khai ở đúng đường dẫn JWKS của Keycloak ({@code {issuer}/protocol/openid-connect/certs}). Nhờ vậy test
 * chạy bean {@code JwtDecoder} thật của lõi (tải JWKS qua HTTP, kiểm chữ ký, issuer, audience, hạn) với token ký tay, mà
 * không cần Docker hay Keycloak. Đặt {@link #issuer()} vào {@code spring.security.oauth2.resourceserver.jwt.issuer-uri}
 * bằng {@code @DynamicPropertySource}.
 * <p>
 * Chỉ dùng để thử đường xác thực của lõi (mã lỗi, header 401); hành vi với token Keycloak thật do {@code KeycloakIT}
 * kiểm. Khởi động một lần khi lớp được nạp, giữ đến hết JVM (luồng của máy chủ là luồng nền).
 */
public final class LocalJwtIssuer {

    private static final String REALM_PATH = "/realms/mep";
    private static final String JWKS_PATH = REALM_PATH + "/protocol/openid-connect/certs";
    private static final String KEY_ID = "local-test-key";

    private static final RSAKey SIGNING_KEY = generateKey();
    private static final String ISSUER = startJwksServer();

    private LocalJwtIssuer() {}

    /** Issuer của token do lớp này cấp. */
    public static String issuer() {
        return ISSUER;
    }

    /**
     * Claim của một access token hợp lệ cho lõi tại thời điểm {@code now}: đúng issuer, audience {@code mep-core}, còn
     * hạn 5 phút, kèm {@code tenant_id}, {@code preferred_username} và {@code azp} của người dùng mẫu. Test đổi đúng
     * claim cần thử trên builder này rồi gọi {@link #sign}.
     */
    public static JWTClaimsSet.Builder validClaims(Instant now, String subject, String tenantId) {
        return new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(subject)
                .audience(List.of("mep-core"))
                .issueTime(Date.from(now.minusSeconds(10)))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .claim("tenant_id", tenantId)
                .claim("preferred_username", "sales.a")
                .claim("azp", "mep-dev-cli");
    }

    /** Ký claim bằng khóa của lớp này (RS256, như Keycloak) và trả chuỗi JWT. */
    public static String sign(JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256)
                            .keyID(KEY_ID)
                            .type(JOSEObjectType.JWT)
                            .build(),
                    claims);
            jwt.sign(new RSASSASigner(SIGNING_KEY));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Không ký được JWT thử", e);
        }
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID(KEY_ID).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("Không sinh được khóa RSA cho JWT thử", e);
        }
    }

    private static String startJwksServer() {
        try {
            byte[] jwks = new JWKSet(SIGNING_KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            // 127.0.0.1 tường minh: "localhost" có thể phân giải sang ::1 trong khi máy chủ chỉ nghe IPv4.
            InetAddress loopback = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
            HttpServer server = HttpServer.create(new InetSocketAddress(loopback, 0), 0);
            server.createContext(JWKS_PATH, exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, jwks.length);
                try (OutputStream body = exchange.getResponseBody()) {
                    body.write(jwks);
                }
            });
            server.start();
            return "http://127.0.0.1:" + server.getAddress().getPort() + REALM_PATH;
        } catch (IOException e) {
            throw new UncheckedIOException("Không mở được máy chủ JWKS cho JWT thử", e);
        }
    }
}
