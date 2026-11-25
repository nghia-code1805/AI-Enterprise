package vn.mep.platform;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.sample.SampleDocument;
import vn.mep.testsupport.sample.SampleDocumentController;
import vn.mep.testsupport.sample.SampleDocumentRepository;
import vn.mep.testsupport.sample.SampleDocumentService;
import vn.mep.testsupport.security.MepKeycloak;

/**
 * Cả chuỗi bảo mật của lõi với token thật của Keycloak thật (ADR 0013): token xin từ container của {@link MepKeycloak}
 * theo đúng realm {@code mep} của dev, đi qua {@code JwtDecoder} thật (JWKS tải qua HTTP, kiểm issuer, audience và
 * hạn), bộ chuyển claim, {@code TenantContextFilter}, phân quyền ở service và RLS của PostgreSQL. Khác {@code
 * SecurityWebIT} (khóa ký cục bộ) và {@code AuthorizationGateIT} (principal dựng tay): ở đây không dựng giả thứ gì
 * giữa Keycloak và database.
 * <p>
 * Đây cũng là test đầu tiên đi qua {@code CachingPermissionResolver} thật bằng token thật; mỗi test dùng một bộ quyền
 * cố định nên cache TTL 60 giây không làm lệch kết quả. Profile {@code dev} nạp quyền mẫu của bảy người dùng
 * ({@code application-dev.yml}); profile {@code api} phải khai lại vì {@code @ActiveProfiles} thay profile mặc định.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@ActiveProfiles({"api", "dev"})
@Import({SampleDocumentService.class, SampleDocumentController.class})
// Thay hẳn danh sách quyền dev của admin.b (không đụng sales.a: test /api/me dưới khẳng định đúng quyền dev).
// Dạng ngoặc vuông giữ nguyên khóa UUID của map.
@TestPropertySource(properties = "mep.security.static-grants[0193a000-0000-7000-8000-0000000000b0]=tst.sample:read")
class KeycloakIT {

    private static final String ME = "/api/me";
    private static final String DOCUMENTS = "/api/test/sample-documents";

    /**
     * Mô tả lỗi audience mà {@code MepJwtValidators} đặt vào {@code WWW-Authenticate}. Lớp đó nằm ở gói {@code internal}
     * và chuỗi là hằng {@code private} của nó, nên test chép lại: đổi chuỗi ở đó thì test này đỏ và phải sửa theo.
     */
    private static final String AUDIENCE_REJECTED = "Token audience is not accepted";

    @Autowired
    MockMvc mvc;

    @Autowired
    SampleDocumentRepository repository;

    @Autowired
    MutableClock clock;

    @DynamicPropertySource
    static void keycloakIssuer(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", MepKeycloak::issuer);
    }

    /**
     * Context test đặt {@code Clock} ở một mốc cố định trong quá khứ và {@code MepTestStateReset} đưa về mốc đó trước
     * mỗi test, còn token của Keycloak mang thời điểm thật. Phải đặt đồng hồ về giờ thật (sau lần đặt lại, nên làm ở
     * đây) để việc kiểm hạn token có nghĩa: nếu không, token đã hết hạn thật vẫn lọt qua.
     */
    @BeforeEach
    void useRealTime() {
        clock.setInstant(Clock.systemUTC().instant());
    }

    @Test
    void realUserTokenReachesApiMe() throws Exception {
        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, bearer(MepKeycloak.passwordToken("sales.a"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("USER"))
                .andExpect(jsonPath("$.name").value("sales.a"))
                .andExpect(jsonPath("$.userId").value(USER_A.toString()))
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath(
                        "$.permissions", contains("sales.order:create", "sales.order:read", "sales.quote:create")));
    }

    /**
     * Người dùng tenant B có token thật hợp lệ và có quyền đọc, nhưng chỉ thấy dòng của tenant B: tenant lấy từ claim
     * {@code tenant_id} do Keycloak ký, rồi RLS của database lọc dòng tenant A.
     */
    @Test
    void realTokenOfTenantBDoesNotSeeTenantAData() throws Exception {
        String codeA = uniqueCode("A");
        String codeB = uniqueCode("B");
        asTenant(TENANT_A, () -> repository.save(new SampleDocument(codeA, BigDecimal.ZERO)));
        asTenant(TENANT_B, () -> repository.save(new SampleDocument(codeB, BigDecimal.ZERO)));

        mvc.perform(get(DOCUMENTS).header(HttpHeaders.AUTHORIZATION, bearer(MepKeycloak.passwordToken("admin.b"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].code", hasItem(codeB)))
                .andExpect(jsonPath("$[*].code", not(hasItem(codeA))))
                .andExpect(jsonPath("$[*].tenantId", everyItem(equalTo(TENANT_B.toString()))));
    }

    @Test
    void serviceTokenIsRecognisedWithoutTenant() throws Exception {
        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, bearer(MepKeycloak.clientCredentialsToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("SERVICE"))
                .andExpect(jsonPath("$.name").value(MepKeycloak.INTEGRATION_CLIENT))
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(jsonPath("$.userId").doesNotExist())
                // Quyền của client dịch vụ khai ở mep.security.service-clients (application.yml), không đến từ
                // Keycloak.
                .andExpect(jsonPath("$.permissions", hasItem("integration.callback:write")))
                .andExpect(jsonPath("$.grants", empty()));
    }

    /**
     * Token hợp lệ của realm nhưng cấp cho client khác (không có audience {@code mep-core}) thì lõi không nhận. Token
     * {@code admin-cli} cũng không có {@code tenant_id} và {@code azp} không phải client dịch vụ, nên nếu bộ kiểm
     * audience bị gỡ thì bộ chuyển claim vẫn trả 401 vì lý do khác: chỉ khẳng định 401 là không phân biệt được hai
     * trường hợp. Vì vậy test ghim cả mô tả lỗi trong header {@code WWW-Authenticate} (chuỗi của {@code
     * MepJwtValidators}, giống cách {@code SecurityWebIT} ghim lý do từ chối).
     */
    @Test
    void tokenWithoutCoreAudienceIsRejected() throws Exception {
        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, bearer(MepKeycloak.adminCliToken("sales.a"))))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("error=\"invalid_token\"")))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString(AUDIENCE_REJECTED)));
    }

    @Test
    void garbageTokenIsRejected() throws Exception {
        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, bearer("abc.def.ghi")))
                .andExpect(status().isUnauthorized());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    /** Mã duy nhất trong cả lượt chạy (cột {@code code} dài tối đa 30 ký tự); mọi IT dùng chung một database. */
    private static String uniqueCode(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
