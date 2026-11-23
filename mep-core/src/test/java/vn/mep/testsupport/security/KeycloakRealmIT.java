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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
