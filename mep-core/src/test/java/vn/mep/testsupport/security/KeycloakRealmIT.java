package vn.mep.testsupport.security;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hợp đồng của realm {@code mep} ({@code infra/keycloak/realm-mep.json}, ADR 0013) mà lõi, gateway và các test sau
 * dựa vào: người dùng mẫu, claim {@code tenant_id} và {@code sub}, audience {@code mep-core}, client dịch vụ không có
 * tenant. Dùng Keycloak thật của {@link MepKeycloak}, không cần Spring; máy không có Docker thì test tự bỏ qua. Chỉ
 * giải mã payload JWT, không kiểm chữ ký (việc của lõi, kiểm ở test bảo mật).
 */
@Testcontainers(disabledWithoutDocker = true)
class KeycloakRealmIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final RestClient REST = RestClient.create();

    @Test
    void userTokenCarriesTenantAndUuidSubject() {
        JsonNode claims = claims(MepKeycloak.passwordToken("sales.a"));

        assertThat(claims.path("tenant_id").asString()).isEqualTo(TENANT_A.toString());
        assertThat(claims.path("sub").asString()).isEqualTo(USER_A.toString());
        assertThat(audiences(claims)).contains(MepKeycloak.CORE_AUDIENCE);
        assertThat(claims.path("azp").asString()).isEqualTo(MepKeycloak.DEV_CLI_CLIENT);
        assertThat(claims.path("iss").asString()).isEqualTo(MepKeycloak.issuer());
    }

    /** Bảy người dùng mẫu của ADR 0013: id (= {@code sub}) và tenant cố định, để các test sau dùng làm hằng. */
    @ParameterizedTest(name = "{0} -> tenant {2}")
    @CsvSource({
        "admin.a, 0193a000-0000-7000-8000-0000000000a0, 0193a000-0000-7000-8000-00000000000a",
        "sales.a, 0193a000-0000-7000-8000-0000000000a1, 0193a000-0000-7000-8000-00000000000a",
        "salesmgr.a, 0193a000-0000-7000-8000-0000000000a2, 0193a000-0000-7000-8000-00000000000a",
        "accountant.a, 0193a000-0000-7000-8000-0000000000a3, 0193a000-0000-7000-8000-00000000000a",
        "chief.a, 0193a000-0000-7000-8000-0000000000a4, 0193a000-0000-7000-8000-00000000000a",
        "admin.b, 0193a000-0000-7000-8000-0000000000b0, 0193a000-0000-7000-8000-00000000000b",
        "sales.b, 0193a000-0000-7000-8000-0000000000b1, 0193a000-0000-7000-8000-00000000000b"
    })
    void everySampleUserMapsToItsFixedIdAndTenant(String username, String userId, String tenantId) {
        JsonNode claims = claims(MepKeycloak.passwordToken(username));

        assertThat(claims.path("sub").asString()).isEqualTo(userId);
        assertThat(claims.path("tenant_id").asString()).isEqualTo(tenantId);
        assertThat(audiences(claims)).contains(MepKeycloak.CORE_AUDIENCE);
    }

    @Test
    void serviceTokenHasNoTenant() {
        JsonNode claims = claims(MepKeycloak.clientCredentialsToken());

        assertThat(claims.has("tenant_id")).isFalse();
        assertThat(claims.path("azp").asString()).isEqualTo(MepKeycloak.INTEGRATION_CLIENT);
        assertThat(audiences(claims)).contains(MepKeycloak.CORE_AUDIENCE);
    }

    @Test
    void adminCliTokenLacksCoreAudience() {
        JsonNode claims = claims(MepKeycloak.adminCliToken("sales.a"));

        assertThat(claims.path("azp").asString()).isEqualTo(MepKeycloak.ADMIN_CLI_CLIENT);
        assertThat(audiences(claims)).doesNotContain(MepKeycloak.CORE_AUDIENCE);
    }

    /**
     * Người dùng không tự đổi được {@code tenant_id}: thuộc tính khai {@code edit: ["admin"]} nên Account REST API
     * ({@code POST {issuer}/account} với token của chính người dùng) từ chối. Bước chốt là đọc lại bằng Admin REST API.
     */
    @Test
    void userCannotChangeOwnTenantId() {
        String userToken = MepKeycloak.passwordToken("sales.a");
        String accountUrl = MepKeycloak.issuer() + "/account";

        // Gửi lại đúng hồ sơ hiện có, chỉ đổi tenant_id sang tenant B.
        JsonNode profile = JSON.readTree(get(accountUrl, userToken));
        Map<String, Object> changed = new LinkedHashMap<>();
        for (String field : List.of("username", "firstName", "lastName", "email")) {
            changed.put(field, profile.path(field).asString());
        }
        changed.put("attributes", Map.of("tenant_id", List.of(TENANT_B.toString())));

        Reply reply = REST.post()
                .uri(accountUrl)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(changed))
                .exchange((request, response) -> new Reply(
                        response.getStatusCode().value(),
                        Objects.requireNonNullElse(response.bodyTo(String.class), "")));

        // Keycloak 26.8 trả 400 với lỗi "error-user-attribute-read-only" cho đúng trường tenant_id; nếu bản sau chỉ bỏ
        // qua thay vì báo lỗi thì khẳng định dưới đây (tenant không đổi) vẫn là chốt chặn, còn hai dòng này cần sửa.
        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.body()).contains("tenant_id").contains("error-user-attribute-read-only");

        JsonNode stored = JSON.readTree(get(
                MepKeycloak.baseUrl() + "/admin/realms/" + MepKeycloak.REALM + "/users/" + USER_A,
                MepKeycloak.masterAdminToken()));
        assertThat(stored.path("attributes").path("tenant_id").path(0).asString())
                .isEqualTo(TENANT_A.toString());
    }

    /** Client công khai của SPA chỉ đi qua authorization code + PKCE: đổi mật khẩu lấy token bị từ chối. */
    @Test
    void mepWebRejectsPasswordGrant() {
        Reply reply = tokenRequest(
                form("grant_type", "password", "client_id", "mep-web", "username", "sales.a", "password", "sales.a"));

        assertThat(reply.status()).isBetween(400, 499);
        assertThat(JSON.readTree(reply.body()).path("error").asString()).isEqualTo("unauthorized_client");
    }

    /** Client dịch vụ của gateway chỉ có client credentials, kể cả khi gửi đúng secret. */
    @Test
    void mepIntegrationRejectsPasswordGrant() {
        Reply reply = tokenRequest(form(
                "grant_type", "password",
                "client_id", MepKeycloak.INTEGRATION_CLIENT,
                "client_secret", MepKeycloak.INTEGRATION_SECRET,
                "username", "sales.a",
                "password", "sales.a"));

        assertThat(reply.status()).isBetween(400, 499);
        assertThat(JSON.readTree(reply.body()).path("error").asString()).isEqualTo("unauthorized_client");
    }

    /**
     * Quản trị viên tạo người dùng thiếu {@code tenant_id} phải bị user profile từ chối (thuộc tính bắt buộc cho vai trò
     * {@code admin}); nếu được tạo thì token của người đó không có tenant, lõi từ chối ở mọi request.
     */
    @Test
    void adminCannotCreateUserWithoutTenantId() {
        String username = "no.tenant." + UUID.randomUUID();
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", username);
        user.put("enabled", true);
        user.put("email", username + "@mep.test");
        user.put("firstName", "Thiếu");
        user.put("lastName", "tenant");

        String usersUrl = MepKeycloak.baseUrl() + "/admin/realms/" + MepKeycloak.REALM + "/users";
        Reply reply = REST.post()
                .uri(usersUrl)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + MepKeycloak.masterAdminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(user))
                .exchange((request, response) -> new Reply(
                        response.getStatusCode().value(),
                        Objects.requireNonNullElse(response.bodyTo(String.class), "")));

        if (reply.status() == 201) {
            // Dọn người dùng lỡ tạo ra rồi mới báo lỗi, để không để rác trong realm dùng chung.
            JsonNode created = JSON.readTree(
                    get(usersUrl + "?username=" + username + "&exact=true", MepKeycloak.masterAdminToken()));
            REST.delete()
                    .uri(usersUrl + "/" + created.path(0).path("id").asString())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + MepKeycloak.masterAdminToken())
                    .retrieve()
                    .toBodilessEntity();
        }
        assertThat(reply.status()).as("thân phản hồi: %s", reply.body()).isEqualTo(400);
        assertThat(reply.body()).contains("tenant_id");
    }

    /** SPA không xin refresh token ngoại tuyến: realm không đưa {@code offline_access} vào scope nào của {@code mep-web}. */
    @Test
    void mepWebClientScopesExcludeOfflineAccess() {
        String token = MepKeycloak.masterAdminToken();
        String clientsUrl = MepKeycloak.baseUrl() + "/admin/realms/" + MepKeycloak.REALM + "/clients";
        String clientId = JSON.readTree(get(clientsUrl + "?clientId=mep-web", token))
                .path(0)
                .path("id")
                .asString();

        List<String> defaults = names(get(clientsUrl + "/" + clientId + "/default-client-scopes", token));
        List<String> optionals = names(get(clientsUrl + "/" + clientId + "/optional-client-scopes", token));

        assertThat(defaults).contains("acr", "basic", "email", "profile", "roles", "web-origins");
        assertThat(defaults).doesNotContain("offline_access");
        assertThat(optionals).doesNotContain("offline_access");
    }

    private static List<String> names(String json) {
        List<String> result = new ArrayList<>();
        JSON.readTree(json).forEach(scope -> result.add(scope.path("name").asString()));
        return result;
    }

    private static MultiValueMap<String, String> form(String... keyValues) {
        LinkedMultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            form.add(keyValues[i], keyValues[i + 1]);
        }
        return form;
    }

    private static Reply tokenRequest(MultiValueMap<String, String> form) {
        return REST.post()
                .uri(MepKeycloak.issuer() + "/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body(form)
                .exchange((request, response) -> new Reply(
                        response.getStatusCode().value(),
                        Objects.requireNonNullElse(response.bodyTo(String.class), "")));
    }

    private record Reply(int status, String body) {}

    private static String get(String url, String token) {
        return Objects.requireNonNull(REST.get()
                .uri(url)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(String.class));
    }

    /** Payload của JWT (đoạn giữa, Base64URL); không kiểm chữ ký. */
    private static JsonNode claims(String jwt) {
        String[] parts = jwt.split("\\.");
        assertThat(parts).hasSize(3);
        return JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
    }

    /** Claim {@code aud} có thể là một chuỗi hoặc một mảng; thiếu thì là danh sách rỗng. */
    private static List<String> audiences(JsonNode claims) {
        JsonNode aud = claims.path("aud");
        List<String> result = new ArrayList<>();
        if (aud.isArray()) {
            aud.forEach(item -> result.add(item.asString()));
        } else if (aud.isString()) {
            result.add(aud.asString());
        }
        return result;
    }
}
