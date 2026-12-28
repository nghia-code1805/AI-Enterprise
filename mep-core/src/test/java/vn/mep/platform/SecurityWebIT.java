package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.containsStringIgnoringCase;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;

import com.nimbusds.jwt.JWTClaimsSet;
import jakarta.servlet.DispatcherType;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.sample.TenantProbeController;
import vn.mep.testsupport.security.LocalJwtIssuer;
import vn.mep.testsupport.security.Rfc6750Syntax;
import vn.mep.testsupport.security.WithMepUser;

/**
 * Bảo vệ web của lõi (ADR 0013) qua MockMvc, trên chuỗi bộ lọc thật của Spring Security: không token là 401, tenant
 * của request lấy từ principal chứ không từ client, actuator chỉ công khai phần health, header bảo mật và CORS.
 * <p>
 * Phần actuator ở đây là chế độ cùng cổng: {@code @MepIntegrationTest} bỏ cổng quản lý riêng nên actuator nằm cùng
 * context với API. Ở máy chủ thật có cổng quản lý riêng (M6), cổng ứng dụng không phục vụ actuator (health là 404) và
 * health, prometheus chỉ có ở cổng quản lý; {@code ManagementPortIT} kiểm chế độ đó.
 * <p>
 * {@code @WithMepUser} đưa principal vào security context thay cho JWT. Token thật đi qua bean {@code JwtDecoder} của
 * lõi với khóa của {@link LocalJwtIssuer} (JWKS qua HTTP cục bộ): test ghim mã lỗi và cú pháp header 401. Từng bộ kiểm
 * claim có unit test riêng ({@code MepJwtValidatorsTest}, {@code MepJwtAuthenticationConverterTest}); hành vi với token
 * của Keycloak thật do {@code KeycloakIT} kiểm.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@Import(TenantProbeController.class)
class SecurityWebIT {

    private static final String PROBE = "/api/test/tenant-probe";
    private static final String WEB_ORIGIN = "http://localhost:4200";

    @Autowired
    MockMvc mvc;

    @Autowired
    MutableClock clock;

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", LocalJwtIssuer::issuer);
    }

    @Test
    void requestWithoutTokenIsUnauthorized() throws Exception {
        mvc.perform(get(PROBE))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));
    }

    @Test
    void malformedTokenIsUnauthorizedWithInvalidTokenError() throws Exception {
        MvcResult result = mvc.perform(get(PROBE).header(HttpHeaders.AUTHORIZATION, "Bearer khong.phai.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("error=\"invalid_token\"")))
                .andReturn();

        assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).matches(Rfc6750Syntax.HEADER_VALUE);
    }

    /**
     * Thiếu token: thân lỗi {@code ProblemDetail} tiếng Việt (ADR 0014) cùng header {@code WWW-Authenticate: Bearer}
     * do resource server đặt; hai thứ cùng có mặt, thân lỗi không thay thế thử thách của RFC 6750.
     */
    @Test
    void missingTokenGetsProblemBodyAndBearerChallenge() throws Exception {
        mvc.perform(get("/api/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-UNAUTHENTICATED"))
                .andExpect(jsonPath("$.type").value("urn:mep:problem:MEP-API-UNAUTHENTICATED"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.instance").value("/api/me"))
                .andExpect(jsonPath("$.errors").isArray())
                .andExpect(jsonPath("$.traceId", matchesPattern("^[0-9a-f]{32}$")));
    }

    /**
     * Token sai dạng: header {@code WWW-Authenticate} vẫn là tiếng Anh ASCII (RFC 6750, mục 3; Ruling 4 của M3) còn
     * thân lỗi là tiếng Việt. Hai ngôn ngữ ở hai nơi là chủ ý: header đi nguyên vào tham số {@code error_description}.
     */
    @Test
    void invalidTokenKeepsAsciiChallengeAndGetsVietnameseBody() throws Exception {
        MvcResult result = mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer khong.phai.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("error=\"invalid_token\"")))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-UNAUTHENTICATED"))
                .andExpect(jsonPath("$.detail")
                        .value("Thiếu token, token không hợp lệ hoặc đã hết hạn. Hãy đăng nhập lại."))
                .andReturn();

        assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).matches(Rfc6750Syntax.HEADER_VALUE);
    }

    /** Đăng nhập rồi nhưng thiếu quyền actuator: 403 có thân lỗi tiếng Việt; header {@code Bearer} do delegate đặt. */
    @Test
    @WithMepUser
    void forbiddenActuatorGetsProblemBody() throws Exception {
        mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isForbidden())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.detail").value("Bạn không có quyền thực hiện thao tác này."))
                .andExpect(jsonPath("$.instance").value("/actuator/prometheus"))
                .andExpect(jsonPath("$.traceId", matchesPattern("^[0-9a-f]{32}$")));
    }

    /** Đối chứng cho các test từ chối bên dưới: cùng đường đi, token hợp lệ thì qua và tenant lấy từ token. */
    @Test
    void validSignedTokenIsAcceptedAndTenantComesFromItsClaims() throws Exception {
        String token = LocalJwtIssuer.sign(validClaims().build());

        mvc.perform(get(PROBE).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.userId").value(USER_A.toString()));
    }

    /**
     * Token của client dịch vụ ({@code azp} khai ở {@code mep.security.service-clients}, không có {@code tenant_id}) đi hết
     * chuỗi bảo mật thật: bộ giải mã tải JWKS, bộ kiểm claim, bộ chuyển claim rồi tới endpoint thăm dò. Được nhận (200, không
     * phải 401) nhưng không có phạm vi tenant: {@code TenantContextFilter} chỉ đặt tenant cho {@code CurrentUser} (ADR 0013),
     * nên cả tenant lẫn người dùng của request đều {@code null}; đây là lý do truy cập bảng có RLS bằng token này thấy 0 dòng.
     * Tenant client gửi lên qua query và header cũng không đổi được điều đó.
     */
    @Test
    void serviceTokenPassesTheRealChainWithoutTenant() throws Exception {
        String token = LocalJwtIssuer.sign(validClaims()
                .claim("tenant_id", null)
                .claim("azp", "mep-integration")
                .build());

        mvc.perform(get(PROBE)
                        .param("tenantId", TENANT_B.toString())
                        .header("X-Tenant-Id", TENANT_B.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(jsonPath("$.userId").doesNotExist());
    }

    /**
     * Mọi lý do từ chối token đi qua chuỗi bảo mật thật (decoder tải JWKS, bộ kiểm claim, bộ chuyển claim) đều trả 401
     * {@code invalid_token}, và header {@code WWW-Authenticate} chỉ gồm ASCII in được (RFC 6750, mục 3): Tomcat thay
     * ký tự ngoài Latin-1 bằng dấu cách nên mô tả tiếng Việt làm hỏng header. {@code description} ghim đúng lý do, để
     * test không xanh chỉ vì token bị từ chối nhầm chỗ.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedTokens")
    void rejectedTokenGetsInvalidTokenChallengeWithAsciiDescription(
            String name, UnaryOperator<JWTClaimsSet.Builder> corruption, String description) throws Exception {
        String token = LocalJwtIssuer.sign(corruption.apply(validClaims()).build());

        MvcResult result = mvc.perform(get(PROBE).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andReturn();

        String challenge = result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE);
        assertThat(challenge)
                .startsWith("Bearer ")
                .contains("error=\"invalid_token\"")
                .contains(description)
                .matches(Rfc6750Syntax.HEADER_VALUE);
    }

    static Stream<Arguments> rejectedTokens() {
        return Stream.of(
                rejection("tenant_id is empty", b -> b.claim("tenant_id", ""), "tenant_id"),
                rejection("tenant_id is not a UUID", b -> b.claim("tenant_id", "khong-phai-uuid"), "tenant_id"),
                rejection("sub is not a UUID", b -> b.subject("khong-phai-uuid"), "sub claim"),
                rejection(
                        "no tenant_id and unknown client",
                        b -> b.claim("tenant_id", null).claim("azp", "admin-cli"),
                        "service client"),
                // Allowlist client người dùng (M6): token có tenant_id mà azp là client khác của realm, hoặc không có
                // azp.
                rejection(
                        "user token from a client outside user-clients",
                        b -> b.claim("azp", "admin-cli"),
                        "allowed to issue user"),
                rejection("user token without azp", b -> b.claim("azp", null), "allowed to issue user"),
                rejection("audience is not mep-core", b -> b.audience("account"), "audience"),
                // Token ràng buộc khóa DPoP (cnf.jkt) mà gửi như Bearer: lõi không kiểm khóa người gửi nên không nhận.
                rejection(
                        "token is bound to a DPoP key",
                        b -> b.claim("cnf", Map.of("jkt", "0ZcOCORZNYy-DWpqq30jZyJGHTN0d2HglBV3uiguA4I")),
                        "bound to a key or certificate"),
                rejection(
                        "token is expired",
                        b -> b.issueTime(Date.from(Instant.EPOCH))
                                .expirationTime(Date.from(Instant.EPOCH.plusSeconds(60))),
                        "expired"),
                rejection("issuer is another realm", b -> b.issuer("http://127.0.0.1:1/realms/khac"), "iss claim"));
    }

    private static Arguments rejection(
            String name, UnaryOperator<JWTClaimsSet.Builder> corruption, String description) {
        return Arguments.of(name, corruption, description);
    }

    /** Claim của token hợp lệ tại thời điểm của đồng hồ test (bean {@code Clock} của context là {@code MutableClock}). */
    private JWTClaimsSet.Builder validClaims() {
        return LocalJwtIssuer.validClaims(clock.instant(), USER_A.toString(), TENANT_A.toString());
    }

    @Test
    @WithMepUser
    void filterPutsTokenTenantIntoTenantContext() throws Exception {
        mvc.perform(get(PROBE).param("tenantId", TENANT_B.toString()).header("X-Tenant-Id", TENANT_B.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.userId").value(USER_A.toString()));
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void prometheusWithoutTokenIsUnauthorized() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMepUser
    void prometheusWithoutActuatorPermissionIsForbidden() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isForbidden());
    }

    @Test
    @WithMepUser(permissions = "platform.actuator:read")
    void prometheusWithActuatorPermissionIsServed() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk());
    }

    @Test
    @WithMepUser
    void securityHeadersArePresent() throws Exception {
        mvc.perform(get(PROBE))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));
    }

    @Test
    void corsPreflightFromWebOriginIsAllowed() throws Exception {
        mvc.perform(options(PROBE)
                        .header(HttpHeaders.ORIGIN, WEB_ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(
                                HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                                "authorization,content-type,idempotency-key,if-match"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_ORIGIN))
                // Mọi PUT/POST JSON của giao diện gửi cả Content-Type: ghim đủ bốn header được phép.
                .andExpect(header().string(
                                HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS,
                                allOf(
                                        containsStringIgnoringCase("Authorization"),
                                        containsStringIgnoringCase("Content-Type"),
                                        containsStringIgnoringCase("Idempotency-Key"),
                                        containsStringIgnoringCase("If-Match"))));
    }

    /** Giao diện đọc được tên tệp tải xuống và các header của hợp đồng API. */
    @Test
    @WithMepUser
    void responseHeadersTheWebNeedsAreExposed() throws Exception {
        mvc.perform(get("/api/me").header(HttpHeaders.ORIGIN, WEB_ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string(
                                HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                                allOf(
                                        containsStringIgnoringCase("ETag"),
                                        containsStringIgnoringCase("Location"),
                                        containsStringIgnoringCase("Content-Disposition"),
                                        containsStringIgnoringCase("Idempotent-Replayed"))));
    }

    @Test
    void corsPreflightFromOtherOriginIsRejected() throws Exception {
        mvc.perform(options(PROBE)
                        .header(HttpHeaders.ORIGIN, "http://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMepUser
    void unknownPathIsDenied() throws Exception {
        mvc.perform(get("/internal/anything")).andExpect(status().isForbidden());
    }

    /**
     * Resource server của Spring Security 7 tự đăng ký {@code OAuth2ProtectedResourceMetadataFilter} đứng trước bước
     * kiểm quyền, nên đường dẫn này công khai ngoài danh sách quy tắc: cấu hình có chủ đích (RFC 9728) và test này ghim
     * nội dung. Authorization server là issuer của lõi; lõi không ràng buộc token vào chứng chỉ TLS của client nên
     * không được tuyên bố ngược lại; {@code resource} theo URL mà client đã gọi.
     */
    @Test
    void protectedResourceMetadataIsPublicAndPointsAtIssuer() throws Exception {
        mvc.perform(get("/.well-known/oauth-protected-resource").with(request -> {
                    request.setServerName("api.mep.example");
                    return request;
                }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource").value("http://api.mep.example"))
                .andExpect(jsonPath("$.authorization_servers", contains(LocalJwtIssuer.issuer())))
                .andExpect(jsonPath("$.bearer_methods_supported", contains("header")))
                .andExpect(
                        jsonPath("$.tls_client_certificate_bound_access_tokens").value(false));
    }

    /**
     * Filter của Spring khớp cả {@code /.well-known/oauth-protected-resource/**}: RFC 9728 (mục 3.1) cho metadata của
     * một tài nguyên con nằm ở đường dẫn con, nên mọi đường dẫn con cũng công khai, kể cả đường dẫn không tồn tại. Nội
     * dung chỉ là địa chỉ issuer và cách gửi token, không lộ gì về dữ liệu; test ghim để mở rộng này là có chủ đích.
     */
    @Test
    void protectedResourceMetadataSubPathIsPublicToo() throws Exception {
        mvc.perform(get("/.well-known/oauth-protected-resource/api/khong-co-that"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorization_servers", contains(LocalJwtIssuer.issuer())))
                .andExpect(jsonPath("$.bearer_methods_supported", contains("header")));
    }

    /** Chỉ metadata RFC 9728 (GET) được mở; đường dẫn `.well-known` khác và phương thức khác vẫn bị từ chối. */
    @Test
    void otherWellKnownPathsAndMethodsAreDenied() throws Exception {
        mvc.perform(get("/.well-known/openid-configuration")).andExpect(status().isUnauthorized());
        mvc.perform(post("/.well-known/oauth-protected-resource")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMepUser
    void otherWellKnownPathIsForbiddenEvenForLoggedInUser() throws Exception {
        mvc.perform(get("/.well-known/openid-configuration")).andExpect(status().isForbidden());
    }

    /**
     * Tài liệu OpenAPI nằm ở đường dẫn công khai nhưng chỉ có khi bật springdoc (dev, test của OpenAPI). Context mặc
     * định tắt nó ({@code springdoc.api-docs.enabled=false}, cũng là cấu hình ở môi trường thật), nên đường dẫn không
     * có handler và ra 404 {@code MEP-API-NOT-FOUND} qua {@code NoResourceFoundException}: không phải 401/403, vì quy
     * tắc công khai cho request qua kiểm quyền, và không lộ gì cả.
     */
    @Test
    void apiDocsAreNotFoundWhenSpringdocIsDisabled() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
        mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isNotFound());
    }

    /**
     * Container chuyển lỗi sang {@code /error} bằng một lần chuyển tiếp kiểu ERROR. MockMvc không tự chuyển tiếp, nên
     * test dựng lại lần chuyển đó: không được bị che thành 401/403 (yêu cầu gốc đã qua kiểm quyền), còn truy cập
     * thẳng {@code /error} vẫn bị từ chối.
     */
    @Test
    void errorDispatchKeepsOriginalStatusButDirectAccessIsDenied() throws Exception {
        mvc.perform(get("/error").with(request -> {
                    request.setDispatcherType(DispatcherType.ERROR);
                    request.setAttribute("jakarta.servlet.error.status_code", 404);
                    return request;
                }))
                .andExpect(status().isNotFound());

        mvc.perform(get("/error")).andExpect(status().isUnauthorized());
    }
}
