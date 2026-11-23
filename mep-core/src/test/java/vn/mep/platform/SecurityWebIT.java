package vn.mep.platform;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;

import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.sample.TenantProbeController;
import vn.mep.testsupport.security.WithMepUser;

/**
 * Bảo vệ web của lõi (ADR 0013) qua MockMvc, trên chuỗi bộ lọc thật của Spring Security: không token là 401, tenant
 * của request lấy từ principal chứ không từ client, actuator chỉ công khai phần health, header bảo mật và CORS.
 * <p>
 * {@code @WithMepUser} đưa principal vào security context thay cho JWT; phần kiểm JWT (chữ ký, audience, claim)
 * có test riêng ở {@code MepJwtValidatorsTest}, {@code MepJwtAuthenticationConverterTest} và test Keycloak thật.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@Import(TenantProbeController.class)
class SecurityWebIT {

    private static final String PROBE = "/api/test/tenant-probe";
    private static final String WEB_ORIGIN = "http://localhost:4200";

    @Autowired
    MockMvc mvc;

    @Test
    void requestWithoutTokenIsUnauthorized() throws Exception {
        mvc.perform(get(PROBE))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));
    }

    @Test
    void malformedTokenIsUnauthorizedWithInvalidTokenError() throws Exception {
        mvc.perform(get(PROBE).header(HttpHeaders.AUTHORIZATION, "Bearer khong.phai.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("invalid_token")));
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
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,idempotency-key,if-match"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, WEB_ORIGIN));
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
