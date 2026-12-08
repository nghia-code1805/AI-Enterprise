package vn.mep.platform.internal.tenant;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TestPrincipals;

/**
 * Cổng vận hành sổ tenant và kiểm trạng thái ở mỗi request đầu–cuối qua HTTP (ADR 0021): chỉ client dịch vụ có quyền
 * {@code operator.*} đăng ký và đổi trạng thái được, tenant chưa đăng ký hay đang tạm ngưng bị từ chối 403
 * {@code MEP-PLT-TENANT-INACTIVE} trước cả controller, và {@code GET /api/me} có tên doanh nghiệp. Mỗi request tự gắn
 * người gọi bằng {@code authentication(...)} vì MockMvc xóa {@code SecurityContext}.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class TenantApiIT {

    private static final String TENANTS = "/api/operator/tenants";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Test
    void operatorRegistersSuspendsAndReactivatesATenantAndItsUsersFollow() throws Exception {
        String code = uniqueCode();
        MvcResult created = mvc.perform(postJson(TENANTS, "{\"code\":\"" + code + "\",\"name\":\"Công ty Hoa Sen\"}")
                        .with(operator()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(code))
                .andReturn();
        UUID tenant = UUID.fromString(json.readTree(created.getResponse().getContentAsString())
                .get("id")
                .asString());
        UUID user = UUID.randomUUID();

        mvc.perform(get("/api/me").with(userOf(tenant, user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantName").value("Công ty Hoa Sen"));

        mvc.perform(postJson(TENANTS + "/" + tenant + "/suspend", "{\"reason\":\"Nợ phí tháng 11\"}")
                        .with(operator()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/me").with(userOf(tenant, user)))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.code").value("MEP-PLT-TENANT-INACTIVE"))
                .andExpect(jsonPath("$.traceId").exists())
                .andExpect(content().string(not(containsString(tenant.toString()))));

        mvc.perform(postJson(TENANTS + "/" + tenant + "/reactivate", "{}").with(operator()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/me").with(userOf(tenant, user))).andExpect(status().isOk());
    }

    @Test
    void unregisteredTenantIsRejectedLikeASuspendedOne() throws Exception {
        mvc.perform(get("/api/me").with(userOf(UUID.randomUUID(), UUID.randomUUID())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-TENANT-INACTIVE"));
    }

    @Test
    void sampleTenantsCarryTheirNameOnMe() throws Exception {
        mvc.perform(get("/api/me").with(userOf(TENANT_A, USER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantName").value("Doanh nghiệp mẫu A"));
    }

    @Test
    void serviceClientHasNoTenantNameOnMe() throws Exception {
        mvc.perform(get("/api/me").with(operator()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("SERVICE"))
                .andExpect(jsonPath("$.tenantName").value(nullValue()));
    }

    @Test
    void tenantUsersCannotUseTheOperatorApiEvenWithTheAuthorityInTheirToken() throws Exception {
        mvc.perform(postJson(TENANTS, "{\"code\":\"" + uniqueCode() + "\",\"name\":\"Lậu\"}")
                        .with(authentication(TestPrincipals.user(
                                TENANT_A, USER_A, "operator.tenant:create", "operator.tenant:update"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(postJson(TENANTS + "/" + TENANT_A + "/suspend", "{\"reason\":\"x\"}")
                        .with(authentication(TestPrincipals.user(TENANT_A, USER_A, "operator.tenant:update"))))
                .andExpect(status().isForbidden());
        mvc.perform(postJson(TENANTS, "{\"code\":\"" + uniqueCode() + "\",\"name\":\"Lậu\"}")
                        .with(authentication(
                                new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of())))))
                .andExpect(status().isForbidden());
    }

    @Test
    void duplicateCodeAndInvalidBodiesAreRejectedWithTheirOwnCodes() throws Exception {
        String code = uniqueCode();
        mvc.perform(postJson(TENANTS, "{\"code\":\"" + code + "\",\"name\":\"Một\"}")
                        .with(operator()))
                .andExpect(status().isCreated());

        mvc.perform(postJson(TENANTS, "{\"code\":\"" + code + "\",\"name\":\"Hai\"}")
                        .with(operator()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-TENANT-CODE-TAKEN"));
        mvc.perform(postJson(TENANTS, "{\"code\":\"Có Dấu\",\"name\":\"Hỏng\"}").with(operator()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("code"));
        mvc.perform(postJson(
                                TENANTS,
                                "{\"code\":\"" + uniqueCode() + "\",\"name\":\"Hỏng\",\"adminUserId\":\""
                                        + UUID.randomUUID() + "\"}")
                        .with(operator()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(postJson(TENANTS + "/" + UUID.randomUUID() + "/suspend", "{\"reason\":\"x\"}")
                        .with(operator()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
        mvc.perform(postJson(TENANTS + "/" + TENANT_A + "/suspend", "{}").with(operator()))
                .andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- công cụ

    private static RequestPostProcessor operator() {
        return authentication(new MepAuthenticationToken(
                new ServiceClient("mep-ops", Set.of("operator.tenant:create", "operator.tenant:update"))));
    }

    private static RequestPostProcessor userOf(UUID tenant, UUID user) {
        return authentication(TestPrincipals.user(tenant, user));
    }

    private static String uniqueCode() {
        return "t-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
