package vn.mep.testsupport.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ghim các thiết lập bảo mật của file realm {@code infra/keycloak/realm-mep.json} (ADR 0013, M7): đọc thẳng file JSON,
 * không cần Docker, nên đỏ ngay ở {@code verify -DskipITs} khi ai đó nới realm. {@code KeycloakRealmIT} kiểm lại
 * cùng các điều này trên Keycloak thật.
 * <p>
 * Realm chỉ được import khi chưa có (CLAUDE.md, mục Bẫy): sửa file mà không làm mới realm của dev thì dev vẫn chạy
 * bản cũ, còn test này và IT luôn nạp bản mới.
 */
class RealmFileContractTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REALM_FILE = "infra/keycloak/realm-mep.json";
    private static final String UUID_PATTERN = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";

    private static JsonNode realm;

    @BeforeAll
    static void loadRealm() throws IOException {
        realm = JSON.readTree(Files.readString(realmPath(), StandardCharsets.UTF_8));
    }

    @Test
    void realmHardensLoginAndRefreshTokens() {
        assertThat(realm.path("bruteForceProtected").asBoolean()).isTrue();
        assertThat(realm.path("revokeRefreshToken").asBoolean()).isTrue();
        assertThat(realm.path("refreshTokenMaxReuse").asInt(-1)).isZero();
        assertThat(realm.path("accessTokenLifespan").asInt()).isEqualTo(300);
    }

    /** ADR 0023: mức xác thực `mep-mfa` và nhánh OTP của direct grant (token dev không có người gõ OTP). */
    @Test
    void realmDeclaresTheMfaLevelOfAuthentication() {
        assertThat(realm.path("attributes").path("acr.loa.map").asString()).isEqualTo("{\"mep-mfa\":\"2\"}");
        JsonNode forms = flow("forms");
        assertThat(forms.path("authenticationExecutions").findValuesAsString("flowAlias"))
                .containsExactly("Level 1", "Level 2");
        assertThat(flow("Level 2").path("authenticationExecutions").findValuesAsString("authenticator"))
                .contains("conditional-level-of-authentication", "auth-otp-form");
        JsonNode directGrantOtp =
                flow("direct grant").path("authenticationExecutions").get(2);
        assertThat(directGrantOtp.path("flowAlias").asString()).isEqualTo("Direct Grant - Conditional OTP");
        assertThat(directGrantOtp.path("requirement").asString()).isEqualTo("DISABLED");
    }

    private static JsonNode flow(String alias) {
        for (JsonNode flow : realm.path("authenticationFlows")) {
            if (alias.equals(flow.path("alias").asString())) {
                return flow;
            }
        }
        throw new AssertionError("Không có luồng " + alias);
    }

    @Test
    void mepWebIsPublicClientWithAuthorizationCodeAndPkceOnly() {
        JsonNode client = client("mep-web");

        assertThat(client.path("publicClient").asBoolean()).isTrue();
        assertThat(client.path("standardFlowEnabled").asBoolean()).isTrue();
        assertThat(client.path("implicitFlowEnabled").asBoolean()).isFalse();
        assertThat(client.path("directAccessGrantsEnabled").asBoolean()).isFalse();
        assertThat(client.path("serviceAccountsEnabled").asBoolean()).isFalse();
        assertThat(client.path("attributes").path("pkce.code.challenge.method").asString())
                .isEqualTo("S256");
    }

    @Test
    void mepWebUrisAreExactLocalOrigins() {
        JsonNode client = client("mep-web");

        // 4200 là ng serve, 4300 là bản build production của e2e
        // (docs/superpowers/plans/2026-11-30-base-m7-frontend.md).
        assertThat(strings(client.path("redirectUris")))
                .containsExactly("http://localhost:4200/*", "http://localhost:4300/*");
        assertThat(strings(client.path("webOrigins")))
                .containsExactly("http://localhost:4200", "http://localhost:4300");
        assertThat(client.path("attributes").path("post.logout.redirect.uris").asString())
                .isEqualTo("http://localhost:4200/*##http://localhost:4300/*");

        List<String> all = new ArrayList<>();
        all.addAll(strings(client.path("redirectUris")));
        all.addAll(strings(client.path("webOrigins")));
        all.addAll(List.of(client.path("attributes")
                .path("post.logout.redirect.uris")
                .asString()
                .split("##")));
        assertThat(all)
                .as("mọi URI phải là localhost, không có '*' trần hay '+' (mở cho mọi origin)")
                .allSatisfy(uri -> assertThat(uri).startsWith("http://localhost:"))
                .doesNotContain("*", "+");
    }

    @Test
    void mepWebDoesNotOfferOfflineAccess() {
        JsonNode client = client("mep-web");

        // Refresh token ngoại tuyến không hết hạn theo phiên SSO: SPA không xin, realm không cho xin (plan, quyết định
        // 3).
        assertThat(strings(client.path("optionalClientScopes"))).doesNotContain("offline_access");
        assertThat(strings(client.path("defaultClientScopes"))).doesNotContain("offline_access");
        // Thiếu "basic" thì access token mất claim sub (Keycloak 26): lõi từ chối token không có sub.
        assertThat(strings(client.path("defaultClientScopes")))
                .contains("acr", "basic", "email", "profile", "roles", "web-origins");
    }

    @Test
    void mepWebMapsCoreAudienceAndTenantId() {
        JsonNode client = client("mep-web");

        assertThat(mapper(client, "mep-core-audience")
                        .path("config")
                        .path("included.custom.audience")
                        .asString())
                .isEqualTo("mep-core");
        JsonNode tenant = mapper(client, "tenant_id");
        assertThat(tenant.path("config").path("user.attribute").asString()).isEqualTo("tenant_id");
        assertThat(tenant.path("config").path("claim.name").asString()).isEqualTo("tenant_id");
        assertThat(tenant.path("config").path("access.token.claim").asString()).isEqualTo("true");
    }

    @Test
    void mepIntegrationIsConfidentialServiceAccountWithoutTenant() {
        JsonNode client = client("mep-integration");

        assertThat(client.path("publicClient").asBoolean()).isFalse();
        assertThat(client.path("serviceAccountsEnabled").asBoolean()).isTrue();
        assertThat(client.path("standardFlowEnabled").asBoolean()).isFalse();
        assertThat(client.path("implicitFlowEnabled").asBoolean()).isFalse();
        assertThat(client.path("directAccessGrantsEnabled").asBoolean()).isFalse();
        assertThat(mapperNames(client)).doesNotContain("tenant_id");
    }

    /** Client của core-worker chỉ gọi được gateway: audience mep-integration, không có mep-core, không có tenant (ADR 0049). */
    @Test
    void mepCoreWorkerIsConfidentialServiceAccountForTheGatewayOnly() {
        JsonNode client = client("mep-core-worker");

        assertThat(client.path("publicClient").asBoolean()).isFalse();
        assertThat(client.path("serviceAccountsEnabled").asBoolean()).isTrue();
        assertThat(client.path("standardFlowEnabled").asBoolean()).isFalse();
        assertThat(client.path("implicitFlowEnabled").asBoolean()).isFalse();
        assertThat(client.path("directAccessGrantsEnabled").asBoolean()).isFalse();
        assertThat(mapperNames(client)).containsExactly("mep-integration-audience");
        assertThat(mapper(client, "mep-integration-audience")
                        .path("config")
                        .path("included.custom.audience")
                        .asString())
                .isEqualTo("mep-integration");
    }

    @Test
    void mepDevCliOnlyAllowsDirectGrant() {
        JsonNode client = client("mep-dev-cli");

        assertThat(client.path("directAccessGrantsEnabled").asBoolean()).isTrue();
        assertThat(client.path("standardFlowEnabled").asBoolean()).isFalse();
        assertThat(client.path("implicitFlowEnabled").asBoolean()).isFalse();
        assertThat(client.path("serviceAccountsEnabled").asBoolean()).isFalse();
    }

    @Test
    void tenantIdProfileAttributeIsRequiredAdminEditedUuid() {
        JsonNode attribute = tenantIdAttribute();

        // Bắt buộc cho cả admin lẫn user: người tạo qua Admin API thiếu tenant_id bị từ chối thay vì ra token không
        // tenant.
        assertThat(strings(attribute.path("required").path("roles"))).containsExactlyInAnyOrder("admin", "user");
        assertThat(strings(attribute.path("permissions").path("edit"))).containsExactly("admin");
        assertThat(attribute.path("validations").path("pattern").path("pattern").asString())
                .isEqualTo(UUID_PATTERN);
    }

    @Test
    void everySampleUserHasLowercaseUuidTenantId() {
        JsonNode users = realm.path("users");
        assertThat(users.size()).isEqualTo(7);
        for (JsonNode user : users) {
            JsonNode tenant = user.path("attributes").path("tenant_id");
            assertThat(tenant.size())
                    .as("tenant_id của %s", user.path("username").asString())
                    .isEqualTo(1);
            assertThat(tenant.path(0).asString()).matches(UUID_PATTERN);
        }
    }

    private static JsonNode tenantIdAttribute() {
        JsonNode config = realm.path("components")
                .path("org.keycloak.userprofile.UserProfileProvider")
                .path(0)
                .path("config")
                .path("kc.user.profile.config")
                .path(0);
        for (JsonNode attribute : JSON.readTree(config.asString()).path("attributes")) {
            if ("tenant_id".equals(attribute.path("name").asString())) {
                return attribute;
            }
        }
        throw new AssertionError("User profile của realm không khai thuộc tính tenant_id");
    }

    private static JsonNode client(String clientId) {
        for (JsonNode client : realm.path("clients")) {
            if (clientId.equals(client.path("clientId").asString())) {
                return client;
            }
        }
        throw new AssertionError("Realm không có client " + clientId);
    }

    private static JsonNode mapper(JsonNode client, String name) {
        for (JsonNode mapper : client.path("protocolMappers")) {
            if (name.equals(mapper.path("name").asString())) {
                return mapper;
            }
        }
        throw new AssertionError("Client " + client.path("clientId").asString() + " không có mapper " + name);
    }

    private static List<String> mapperNames(JsonNode client) {
        List<String> names = new ArrayList<>();
        client.path("protocolMappers")
                .forEach(mapper -> names.add(mapper.path("name").asString()));
        return names;
    }

    private static List<String> strings(JsonNode array) {
        List<String> result = new ArrayList<>();
        array.forEach(item -> result.add(item.asString()));
        return result;
    }

    /** Đi từ thư mục làm việc lên cha tới khi thấy file realm (Maven chạy test ở thư mục module). */
    private static Path realmPath() {
        Path directory = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path candidate = directory; candidate != null; candidate = candidate.getParent()) {
            Path file = candidate.resolve(REALM_FILE);
            if (Files.isRegularFile(file)) {
                return file;
            }
        }
        throw new AssertionError("Không tìm thấy " + REALM_FILE + " khi đi ngược từ " + directory);
    }
}
