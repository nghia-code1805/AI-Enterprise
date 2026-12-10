package vn.mep.platform.internal.account;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Yêu cầu tài khoản qua HTTP (ADR 0024): quản trị doanh nghiệp gửi (từng người và CSV thô {@code text/csv}), bên vận hành
 * xử lý bằng token dịch vụ, người dùng của tenant không vào được cổng vận hành. Mỗi request tự gắn người gọi bằng
 * {@code authentication(...)} vì MockMvc xóa {@code SecurityContext}.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class AccountRequestApiIT {

    private static final String API = "/api/account-requests";
    private static final String OPS = "/api/operator/account-requests";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Test
    void adminSubmitsOperatorProcessesAndTheTenantSeesTheOutcome() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String username = "api." + UUID.randomUUID().toString().substring(0, 8);

        MvcResult created = mvc.perform(postJson(
                                API,
                                "{\"username\":\"" + username
                                        + "\",\"email\":\"a@x.vn\",\"displayName\":\"Người Một\"}")
                        .with(admin(tenant)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.requestType").value("CREATE_USER"))
                .andExpect(jsonPath("$.provisioned").value(false))
                .andReturn();
        String id = json.readTree(created.getResponse().getContentAsString())
                .get("id")
                .asString();

        mvc.perform(post(OPS + "/" + id + "/claim").with(operator())).andExpect(status().isNoContent());
        mvc.perform(post(OPS + "/" + id + "/claim").with(operator()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-ACCOUNT-REQUEST-INVALID-STATE"));
        mvc.perform(postJson(OPS + "/" + id + "/complete", "{\"keycloakSub\":\"" + UUID.randomUUID() + "\"}")
                        .with(operator()))
                .andExpect(status().isNoContent());

        mvc.perform(get(API + "/" + id).with(admin(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.accountId").exists());
        mvc.perform(get(API + "?status=DONE").with(admin(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void duplicateAndInvalidBodiesGetTheirOwnCodes() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String body = "{\"username\":\"trung.api\",\"email\":\"t@x.vn\",\"displayName\":\"Trùng\"}";
        mvc.perform(postJson(API, body).with(admin(tenant))).andExpect(status().isCreated());

        mvc.perform(postJson(API, body).with(admin(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-ACCOUNT-REQUEST-DUPLICATE"));
        mvc.perform(postJson(API, "{\"username\":\"ab\",\"email\":\"khong\",\"displayName\":\"X\"}")
                        .with(admin(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[?(@.field=='username')]").exists())
                .andExpect(jsonPath("$.errors[?(@.field=='email')]").exists());
        mvc.perform(postJson(
                                API,
                                "{\"username\":\"co.tenant\",\"email\":\"c@x.vn\",\"displayName\":\"C\",\"tenantId\":\""
                                        + UUID.randomUUID() + "\"}")
                        .with(admin(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));
    }

    @Test
    void csvImportTakesARawTextBodyAndReturnsEachLine() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String csv = "username,email,display_name\nnv.mot,mot@x.vn,Nhân viên một\nsai ten,s@x.vn,Sai\n";

        mvc.perform(postJson(API + "/import", csv)
                        .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                        .with(admin(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(1))
                .andExpect(jsonPath("$.rejected").value(1))
                .andExpect(jsonPath("$.lines[0].outcome").value("CREATED"))
                .andExpect(jsonPath("$.lines[0].line").value(2))
                .andExpect(jsonPath("$.lines[1].outcome").value("INVALID"));

        mvc.perform(postJson(API + "/import", "khong,phai,tieu.de\n")
                        .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                        .with(admin(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
    }

    @Test
    void usersWithoutThePermissionAreForbiddenAndTenantUsersCannotUseTheOperatorApi() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        RequestPostProcessor reader = authentication(TestPrincipals.newUser(tenant, "platform.account-request:read"));

        mvc.perform(postJson(API, "{\"username\":\"khong.quyen\",\"email\":\"k@x.vn\",\"displayName\":\"K\"}")
                        .with(reader))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(get(OPS).with(authentication(TestPrincipals.newUser(
                        tenant, "operator.account-request:read", "operator.account-request:process"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(OPS).with(authentication(
                        new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of())))))
                .andExpect(status().isForbidden());
        mvc.perform(get(OPS).with(operator())).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- công cụ

    private static RequestPostProcessor admin(UUID tenant) {
        return authentication(
                TestPrincipals.newUser(tenant, "platform.account-request:read", "platform.account-request:create"));
    }

    private static RequestPostProcessor operator() {
        return authentication(new MepAuthenticationToken(new ServiceClient(
                "mep-ops", Set.of("operator.account-request:read", "operator.account-request:process"))));
    }
}
