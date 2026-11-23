package vn.mep.testsupport.security;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keycloak thật dùng chung cho mọi test danh tính trong một lần chạy: khởi động một lần khi lớp được nạp rồi giữ đến
 * hết JVM (Ryuk dọn container), giống {@code MepPostgres}. Container nạp realm {@code mep} từ
 * {@code infra/keycloak/realm-mep.json} (cùng file với {@code docker-compose.yml}), nên test thấy đúng người dùng,
 * client và claim như môi trường dev (ADR 0013).
 * <p>
 * Keycloak dùng database nhúng của {@code start-dev}, không đụng PostgreSQL của test. Lớp chỉ được nạp khi một test
 * thật sự chạy, nên máy không có Docker không bị kéo vào (test tự bỏ qua trước đó).
 * <p>
 * Mật khẩu người dùng mẫu trùng tên đăng nhập; admin của realm {@code master} là {@code admin/admin}. Chỉ dành cho
 * dev/test.
 */
public final class MepKeycloak {

    /** Realm của MEP. */
    public static final String REALM = "mep";

    /** Audience mà lõi bắt buộc có trong access token. */
    public static final String CORE_AUDIENCE = "mep-core";

    /** Client public chỉ có direct access grant (mật khẩu): curl và test; không bật ở môi trường thật. */
    public static final String DEV_CLI_CLIENT = "mep-dev-cli";

    /** Client confidential của integration-gateway, chỉ service account. */
    public static final String INTEGRATION_CLIENT = "mep-integration";

    /** Secret của {@link #INTEGRATION_CLIENT}, chỉ dành cho dev/test (khớp {@code realm-mep.json}). */
    public static final String INTEGRATION_SECRET = "mep-integration-dev-secret";

    /** Client có sẵn của mọi realm Keycloak (direct access grant); token của nó không có audience {@code mep-core}. */
    public static final String ADMIN_CLI_CLIENT = "admin-cli";

    /** Tài khoản quản trị realm {@code master} (đặt qua {@code KC_BOOTSTRAP_ADMIN_*}); chỉ dành cho dev/test. */
    public static final String MASTER_ADMIN = "admin";

    // Tag này cũng ghi ở docker-compose.yml: đổi cả hai chỗ cùng lúc để test chạy trên đúng bản Keycloak của dev.
    private static final String IMAGE = "quay.io/keycloak/keycloak:26.8";
    private static final String REALM_FILE = "infra/keycloak/realm-mep.json";
    private static final String CONTAINER_REALM_FILE = "/opt/keycloak/data/import/realm-mep.json";
    private static final int HTTP_PORT = 8080;
    private static final int MANAGEMENT_PORT = 9000;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final RestClient REST = RestClient.create();
    private static final GenericContainer<?> CONTAINER = start();

    private MepKeycloak() {}

    /** Địa chỉ gốc của Keycloak (không có đường dẫn realm), ví dụ để gọi {@code /admin/realms/mep/...}. */
    public static String baseUrl() {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(HTTP_PORT);
    }

    /** Issuer của realm {@code mep}: giá trị claim {@code iss} và khóa {@code issuer-uri} của lõi. */
    public static String issuer() {
        return baseUrl() + "/realms/" + REALM;
    }

    /** Access token của người dùng mẫu qua {@link #DEV_CLI_CLIENT} (mật khẩu trùng {@code username}). */
    public static String passwordToken(String username) {
        return passwordToken(REALM, DEV_CLI_CLIENT, username, username);
    }

    /** Access token của service account {@link #INTEGRATION_CLIENT}: không có {@code tenant_id}. */
    public static String clientCredentialsToken() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", INTEGRATION_CLIENT);
        form.add("client_secret", INTEGRATION_SECRET);
        return accessToken(REALM, form);
    }

    /**
     * Access token của người dùng mẫu qua client {@link #ADMIN_CLI_CLIENT} có sẵn của realm {@code mep}: dùng để chứng
     * minh client khác {@link #DEV_CLI_CLIENT} không được cấp audience {@link #CORE_AUDIENCE}.
     */
    public static String adminCliToken(String username) {
        return passwordToken(REALM, ADMIN_CLI_CLIENT, username, username);
    }

    /** Access token của quản trị realm {@code master}, để gọi Admin REST API (đọc lại dữ liệu người dùng). */
    public static String masterAdminToken() {
        return passwordToken("master", ADMIN_CLI_CLIENT, MASTER_ADMIN, MASTER_ADMIN);
    }

    private static String passwordToken(String realm, String clientId, String username, String password) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "password");
        form.add("client_id", clientId);
        form.add("username", username);
        form.add("password", password);
        return accessToken(realm, form);
    }

    private static String accessToken(String realm, MultiValueMap<String, String> form) {
        String body = REST.post()
                .uri(baseUrl() + "/realms/" + realm + "/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String.class);
        return JSON.readTree(body).path("access_token").asString();
    }

    private static GenericContainer<?> start() {
        GenericContainer<?> container = new GenericContainer<>(IMAGE)
                .withCommand("start-dev", "--import-realm")
                .withEnv("KC_HEALTH_ENABLED", "true")
                .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", MASTER_ADMIN)
                .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", MASTER_ADMIN)
                .withCopyFileToContainer(MountableFile.forHostPath(findRealmFile()), CONTAINER_REALM_FILE)
                .withExposedPorts(HTTP_PORT, MANAGEMENT_PORT)
                // Keycloak chỉ nhận request sau khi import xong; /health/ready nằm ở cổng quản trị, không phải 8080.
                .waitingFor(
                        Wait.forHttp("/health/ready").forPort(MANAGEMENT_PORT).forStatusCode(200))
                .withStartupTimeout(Duration.ofMinutes(3));
        container.start();
        return container;
    }

    /** Đi từ thư mục làm việc lên cha cho tới khi thấy {@code infra/keycloak/realm-mep.json} (Maven chạy test ở thư mục module). */
    private static Path findRealmFile() {
        List<Path> tried = new ArrayList<>();
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve(REALM_FILE);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            tried.add(candidate);
        }
        throw new IllegalStateException("Không thấy file realm " + REALM_FILE + "; đã dò: " + tried);
    }
}
