package vn.mep.platform.internal.iam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.USER_B;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Quy ước REST của {@code /api/roles}, {@code /api/users}, {@code /api/permissions} (ADR 0014, ADR 0020): quyền kiểm ở
 * service nên thiếu quyền là 403, {@code POST} cần {@code Idempotency-Key}, sửa và xóa cần {@code If-Match}, phân trang chỉ
 * cho sắp xếp theo thuộc tính khai báo, tenant lấy từ token (tenant khác không thấy dữ liệu), và luồng cảnh báo tách nhiệm
 * đầu–cuối qua HTTP. Mỗi request tự gắn người dùng bằng {@code authentication(...)} vì MockMvc xóa {@code SecurityContext}.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class AccessApiIT {

    private static final String[] ADMIN = {
        "platform.role:read",
        "platform.role:create",
        "platform.role:update",
        "platform.role:cancel",
        "platform.user:read",
        "platform.user:create",
        "platform.user:update",
        "platform.user-role:read",
        "platform.user-role:create",
        "platform.user-role:cancel"
    };

    private static final String[] DIRECTOR = {"platform.user-role:approve", "platform.user-role:read"};

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    /** Quyền thử của chức năng chưa làm, để dựng một cặp tách nhiệm (chạy lại không lỗi). */
    @BeforeEach
    void payrollPermissions() {
        var owner = MepPostgres.jdbcAs(MepPostgres.OWNER);
        for (String action : new String[] {"create", "approve"}) {
            owner.update(
                    "insert into plt.permission (id, code, module, feature, action, sensitive, description)"
                            + " values (gen_random_uuid(), ?, 'hr', 'payroll', ?, false, 'Quyền thử của test')"
                            + " on conflict (code) do nothing",
                    "hr.payroll:" + action,
                    action);
        }
    }

    @Test
    void permissionCatalogIsListedForAnAuthorisedUserOnly() throws Exception {
        mvc.perform(get("/api/permissions").with(as(TENANT_A, USER_A, "platform.role:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].code", hasItem("sales.order:approve")))
                .andExpect(
                        jsonPath("$[?(@.code == 'hr.salary:read')].sensitive").value(hasItem(true)));

        mvc.perform(get("/api/permissions").with(as(TENANT_A, USER_A, "sales.order:read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
    }

    @Test
    void createReadUpdateAndDeleteARoleWithConditionalRequests() throws Exception {
        String name = uniqueName();
        MvcResult created = mvc.perform(
                        postJson("/api/roles", "{\"name\":\"" + name + "\",\"permissions\":[\"sales.order:read\"]}")
                                .with(admin()))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.permissions[0]").value("sales.order:read"))
                .andReturn();
        String id = body(created).get("id").asString();
        String location = created.getResponse().getHeader("Location");
        assertThat(location).isEqualTo("/api/roles/" + id);

        String update = "{\"name\":\"" + name + "\",\"permissions\":[\"sales.order:read\",\"sales.order:approve\"]}";
        mvc.perform(putJson("/api/roles/" + id, update).with(admin()))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("MEP-API-PRECONDITION-REQUIRED"));
        mvc.perform(putJson("/api/roles/" + id, update)
                        .header("If-Match", "\"0\"")
                        .with(admin()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.permissions.length()").value(2));
        mvc.perform(putJson("/api/roles/" + id, update)
                        .header("If-Match", "\"0\"")
                        .with(admin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));

        mvc.perform(get("/api/roles/" + id).with(admin()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""));
        mvc.perform(delete("/api/roles/" + id).with(admin())).andExpect(status().isPreconditionRequired());
        mvc.perform(delete("/api/roles/" + id).header("If-Match", "\"1\"").with(admin()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/roles/" + id).with(admin()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
    }

    @Test
    void sameIdempotencyKeyReplaysTheFirstResponseWithoutCreatingASecondRole() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"name\":\"" + uniqueName() + "\"}";

        MvcResult first = mvc.perform(postJson("/api/roles", body, key).with(admin()))
                .andExpect(status().isCreated())
                .andReturn();
        mvc.perform(postJson("/api/roles", body, key).with(admin()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(body(first).get("id").asString()));
    }

    @Test
    void invalidBodiesAreRejectedWithTheirOwnCodes() throws Exception {
        mvc.perform(postJson("/api/roles", "{\"name\":\"\"}").with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("name")));
        mvc.perform(postJson("/api/roles", "{\"name\":\"" + uniqueName() + "\",\"tenantId\":\"" + TENANT_B + "\"}")
                        .with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));
        mvc.perform(postJson(
                                "/api/roles",
                                "{\"name\":\"" + uniqueName() + "\",\"permissions\":[\"nope.nothing:read\"]}")
                        .with(admin()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-PLT-UNKNOWN-PERMISSION"));
    }

    @Test
    void listingIsPagedAndSortableOnlyByDeclaredProperties() throws Exception {
        mvc.perform(postJson("/api/roles", "{\"name\":\"" + uniqueName() + "\"}")
                        .with(admin()))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/roles?size=1&sort=name,asc").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.size").value(1));
        mvc.perform(get("/api/roles?sort=version,asc").with(admin())).andExpect(status().isBadRequest());
        mvc.perform(get("/api/roles?size=500").with(admin())).andExpect(status().isBadRequest());
    }

    @Test
    void anotherTenantNeitherSeesNorOpensTheRole() throws Exception {
        MvcResult created = mvc.perform(postJson("/api/roles", "{\"name\":\"" + uniqueName() + "\"}")
                        .with(admin()))
                .andExpect(status().isCreated())
                .andReturn();
        String id = body(created).get("id").asString();

        mvc.perform(get("/api/roles/" + id).with(as(TENANT_B, USER_B, ADMIN))).andExpect(status().isNotFound());
        mvc.perform(get("/api/roles?size=200").with(as(TENANT_B, USER_B, ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id == '" + id + "')]").isEmpty());
    }

    @Test
    void dutyConflictIsRaisedOverHttpAndClearedByADirectorsException() throws Exception {
        String user = registerUser();
        String prepare = createRole("{\"name\":\"" + uniqueName() + "\",\"permissions\":[\"hr.payroll:create\"]}");
        String approve = createRole("{\"name\":\"" + uniqueName() + "\",\"permissions\":[\"hr.payroll:approve\"]}");
        mvc.perform(postJson("/api/users/" + user + "/roles", "{\"roleId\":\"" + prepare + "\"}")
                        .with(admin()))
                .andExpect(status().isCreated());

        String assign = "{\"roleId\":\"" + approve + "\"";
        mvc.perform(postJson("/api/users/" + user + "/roles", assign + "}").with(admin()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DUTY-CONFLICT"))
                .andExpect(jsonPath("$.errors[0].field").value("SOD-PAYROLL"));
        mvc.perform(postJson("/api/users/" + user + "/roles", assign + ",\"exception\":{\"reason\":\"tạm thời\"}}")
                        .with(admin()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-PLT-DUTY-EXCEPTION-FORBIDDEN"));
        mvc.perform(postJson("/api/users/" + user + "/roles", assign + ",\"exception\":{\"reason\":\"\"}}")
                        .with(as(TENANT_A, UUID.randomUUID(), DIRECTOR)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(postJson(
                                "/api/users/" + user + "/roles",
                                assign + ",\"exception\":{\"reason\":\"Công ty nhỏ, chỉ có một kế toán\"}}")
                        .with(as(TENANT_A, UUID.randomUUID(), DIRECTOR)))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/users/" + user + "/roles").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[*].orgUnitId").exists());
    }

    @Test
    void userRegistrationAndRevocationFollowTheSameConventions() throws Exception {
        String user = registerUser();
        mvc.perform(postJson("/api/users", "{\"userId\":\"" + user + "\",\"displayName\":\"Trùng\"}")
                        .with(admin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-USER-ALREADY-REGISTERED"));

        String role = createRole("{\"name\":\"" + uniqueName() + "\"}");
        MvcResult assigned = mvc.perform(postJson("/api/users/" + user + "/roles", "{\"roleId\":\"" + role + "\"}")
                        .with(admin()))
                .andExpect(status().isCreated())
                .andReturn();
        String assignmentId = body(assigned).get("id").asString();

        mvc.perform(delete("/api/user-roles/" + assignmentId).with(as(TENANT_A, USER_A, "platform.role:read")))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/user-roles/" + assignmentId).with(admin())).andExpect(status().isNoContent());
        mvc.perform(get("/api/users/" + user + "/roles").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/users/" + user).with(admin()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", matchesPattern("\"\\d+\"")));
    }

    /** ADR 0074: giao ở một đơn vị thì nói ngay bao nhiêu quyền của vai trò không có hiệu lực. */
    @Test
    void assigningWholeTenantPermissionsToAUnitTellsHowManyHaveNoEffect() throws Exception {
        String user = registerUser();
        String role = createRole(
                "{\"name\":\"" + uniqueName()
                        + "\",\"permissions\":[\"accounting.closing:read\",\"accounting.period:read\",\"accounting.journal:read\"]}");
        UUID unit = TenantFixtures.ensureOrgUnit(TENANT_A, UUID.randomUUID());
        String roles = "/api/users/" + user + "/roles";

        mvc.perform(postJson(roles, "{\"roleId\":\"" + role + "\",\"orgUnitId\":\"" + unit + "\"}")
                        .with(admin()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ineffectivePermissions").value(2));
        mvc.perform(postJson(roles, "{\"roleId\":\"" + role + "\"}").with(admin()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ineffectivePermissions").value(0));
        mvc.perform(get("/api/permissions").with(admin()))
                .andExpect(jsonPath("$[?(@.code == 'accounting.closing:read')].wholeTenant")
                        .value(true))
                .andExpect(jsonPath("$[?(@.code == 'accounting.journal:read')].wholeTenant")
                        .value(false));
    }

    @Test
    void theNameOfARoleIsLookedUpByIdInsideTheTenantOnly() throws Exception {
        String name = uniqueName();
        String role = createRole("{\"name\":\"" + name + "\"}");

        mvc.perform(get("/api/labels/ROLE").param("ids", role).with(as(TENANT_A, USER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(role))
                .andExpect(jsonPath("$[0].name").value(name));
        mvc.perform(get("/api/labels/ROLE").param("ids", role).with(as(TENANT_B, USER_B)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    // ---------------------------------------------------------------- công cụ

    private String registerUser() throws Exception {
        String subject = UUID.randomUUID().toString();
        mvc.perform(postJson("/api/users", "{\"userId\":\"" + subject + "\",\"displayName\":\"Người dùng thử\"}")
                        .with(admin()))
                .andExpect(status().isCreated());
        return subject;
    }

    private String createRole(String body) throws Exception {
        MvcResult created = mvc.perform(postJson("/api/roles", body).with(admin()))
                .andExpect(status().isCreated())
                .andReturn();
        return this.body(created).get("id").asString();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private static MockHttpServletRequestBuilder putJson(String uri, String body) {
        return put(uri).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor admin() {
        return as(TENANT_A, USER_A, ADMIN);
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor as(
            UUID tenant, UUID user, String... permissions) {
        MepAuthenticationToken token = TestPrincipals.user(tenant, user, permissions);
        return authentication(token);
    }

    private static String uniqueName() {
        return "Vai trò " + UUID.randomUUID().toString().substring(0, 8);
    }
}
