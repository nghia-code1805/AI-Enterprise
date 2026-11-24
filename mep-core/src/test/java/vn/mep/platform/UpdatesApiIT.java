package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.Ids;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.security.LocalJwtIssuer;

/**
 * {@code GET /api/updates} qua HTTP với JWT thật của {@link LocalJwtIssuer} (ADR 0007, ADR 0014): đi qua {@code JwtDecoder},
 * {@code TenantContextFilter} và {@code UpdatesService} trên PostgreSQL. Không token là 401, token client dịch vụ (không có
 * tenant) là 403, {@code since} sai dạng là 400 ở field {@code since}, {@code since} rỗng như vắng, và phiên bản ra là chuỗi.
 * <p>
 * Mọi IT dùng chung một database: mỗi test dùng tenant ngẫu nhiên của riêng mình.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class UpdatesApiIT {

    private static final String UPDATES = "/api/updates";
    private static final String VOUCHER = "tst.sample_voucher";
    private static final String ORDER = "tst.sample_order";

    @Autowired
    MockMvc mvc;

    @Autowired
    MutableClock clock;

    @Autowired
    PlatformApi platformApi;

    @Autowired
    TransactionTemplate tx;

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", LocalJwtIssuer::issuer);
    }

    @Test
    void requestWithoutTokenIsUnauthorized() throws Exception {
        mvc.perform(get(UPDATES))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-UNAUTHENTICATED"));
    }

    /** Token của client dịch vụ không có tenant và không phải người dùng: không có change feed để trả, nên 403. */
    @Test
    void serviceClientTokenIsForbidden() throws Exception {
        String token = LocalJwtIssuer.sign(LocalJwtIssuer.validClaims(
                        clock.instant(),
                        UUID.randomUUID().toString(),
                        UUID.randomUUID().toString())
                .claim("tenant_id", null)
                .claim("azp", "mep-integration")
                .build());

        mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"))
                .andExpect(jsonPath("$.traceId", matchesPattern("^[0-9a-f]{32}$")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "-1", "1.5", "1e3", "+5", "0x10", "1234567890123456789", "12 34"})
    void malformedSinceIsBadRequestOnFieldSince(String since) throws Exception {
        mvc.perform(get(UPDATES).param("since", since).header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID())))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-INVALID-PARAMETER"))
                .andExpect(jsonPath("$.errors[0].field").value("since"))
                .andExpect(jsonPath("$.traceId", matchesPattern("^[0-9a-f]{32}$")));
    }

    /** {@code since=} (rỗng) là lần hỏi đầu, như vắng tham số: trả phiên bản hiện tại, không có thay đổi. */
    @Test
    void emptySinceBehavesLikeAbsent() throws Exception {
        UUID tenant = UUID.randomUUID();
        notify(tenant, VOUCHER, Ids.newId());

        String absent = mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String emptySince = mvc.perform(
                        get(UPDATES).param("since", "").header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reset").value(false))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.changes", empty()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(emptySince).isEqualTo(absent);
    }

    /**
     * Đầu–cuối: hỏi lần đầu lấy phiên bản (chuỗi), tenant báo thay đổi, hỏi lại với phiên bản đó thì nhận id gom theo topic và một
     * phiên bản mới (cũng là chuỗi); hỏi tiếp với phiên bản mới thì rỗng. Tenant khác không thấy gì.
     */
    @Test
    void returnsChangesGroupedByTopicWithStringVersion() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID otherTenant = UUID.randomUUID();
        UUID v1 = Ids.newId();
        UUID o1 = Ids.newId();
        UUID v2 = Ids.newId();

        String first = mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.version", instanceOf(String.class)))
                .andExpect(jsonPath("$.reset").value(false))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.changes", empty()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String versionOfOther = JsonPath.read(
                mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, bearer(otherTenant)))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.version");
        String version = JsonPath.read(first, "$.version");

        notify(tenant, VOUCHER, v1);
        notify(tenant, ORDER, o1);
        notify(tenant, VOUCHER, v2);

        String second = mvc.perform(
                        get(UPDATES).param("since", version).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version", instanceOf(String.class)))
                .andExpect(jsonPath("$.reset").value(false))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.changes.length()").value(2))
                .andExpect(jsonPath("$.changes[0].topic").value(VOUCHER))
                .andExpect(jsonPath("$.changes[0].ids", contains(v1.toString(), v2.toString())))
                .andExpect(jsonPath("$.changes[1].topic").value(ORDER))
                .andExpect(jsonPath("$.changes[1].ids", contains(o1.toString())))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String newVersion = JsonPath.read(second, "$.version");

        mvc.perform(get(UPDATES).param("since", newVersion).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(newVersion))
                .andExpect(jsonPath("$.changes", empty()));
        mvc.perform(get(UPDATES).param("since", versionOfOther).header(HttpHeaders.AUTHORIZATION, bearer(otherTenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reset").value(false))
                .andExpect(jsonPath("$.changes", empty()));
    }

    /** Tenant lấy từ token, không từ query hay header: {@code tenantId} do client gửi bị bỏ qua. */
    @Test
    void tenantComesFromTokenNotFromRequest() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID otherTenant = UUID.randomUUID();
        String version = JsonPath.read(
                mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.version");
        notify(otherTenant, VOUCHER, Ids.newId());

        MockHttpServletRequestBuilder request = get(UPDATES)
                .param("since", version)
                .param("tenantId", otherTenant.toString())
                .header("X-Tenant-Id", otherTenant.toString())
                .header(HttpHeaders.AUTHORIZATION, bearer(tenant));

        mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.changes", empty()));
    }

    /** Hỏi với phiên bản ở tương lai (ví dụ giao diện giữ phiên bản của database đã khôi phục) thì {@code reset}. */
    @Test
    void futureSinceIsReset() throws Exception {
        UUID tenant = UUID.randomUUID();
        notify(tenant, VOUCHER, Ids.newId());

        mvc.perform(get(UPDATES).param("since", "999999999999999999").header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reset").value(true))
                .andExpect(jsonPath("$.changes", empty()))
                .andExpect(jsonPath("$.version", instanceOf(String.class)));
    }

    private void notify(UUID tenant, String topic, UUID entity) {
        TenantFixtures.runAsTenant(
                tenant, () -> tx.executeWithoutResult(status -> platformApi.notifyChange(topic, entity)));
    }

    /** Header {@code Authorization} với JWT của một người dùng mới thuộc {@code tenant} (đồng hồ của token là đồng hồ test). */
    private String bearer(UUID tenant) {
        JWTClaimsSet claims = LocalJwtIssuer.validClaims(
                        clock.instant(), UUID.randomUUID().toString(), tenant.toString())
                .build();
        return "Bearer " + LocalJwtIssuer.sign(claims);
    }
}
