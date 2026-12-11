package vn.mep.accounting.internal.account;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Hệ thống tài khoản qua HTTP (ADR 0029): mã lỗi {@code MEP-ACC-*}, {@code If-Match}, lọc theo tài khoản cấp 1, cách ly tenant. */
@MepIntegrationTest
@AutoConfigureMockMvc
class AccountApiIT {

    private static final String[] ALL = {
        "accounting.account:read", "accounting.account:create", "accounting.account:update"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @BeforeEach
    void seedCatalog() {
        MepPostgres.jdbcAs(MepPostgres.OWNER).update("""
                        insert into acc.system_account (id, code, name, account_level, parent_code, source_doc, effective_from, created_at, created_by) values
                          (gen_random_uuid(), '995', 'Tài khoản thử HTTP', 1, null, 'test', date '2026-01-01', now(), gen_random_uuid()),
                          (gen_random_uuid(), '996', 'Tài khoản thử HTTP khác', 1, null, 'test', date '2026-01-01', now(), gen_random_uuid())
                        on conflict (code) do nothing
                        """);
    }

    @Test
    void anAccountIsCreatedEditedWithIfMatchAndListedBySystemCode() throws Exception {
        UUID tenant = TenantFixtures.newTenant();

        String id = idOf(mvc.perform(postJson(
                                "/api/accounts",
                                "{\"code\":\"995001\",\"name\":\" Chi tiết \",\"catalogCode\":\"995\"}")
                        .with(user(tenant)))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.name").value("Chi tiết"))
                .andExpect(jsonPath("$.catalogCode").value("995"))
                .andExpect(jsonPath("$.systemCode").value("995"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn());
        mvc.perform(postJson("/api/accounts", "{\"code\":\"996001\",\"name\":\"Khác\",\"catalogCode\":\"996\"}")
                        .with(user(tenant)))
                .andExpect(status().isCreated());

        String update = "{\"name\":\"Tên mới\",\"status\":\"ACTIVE\"}";
        mvc.perform(put("/api/accounts/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(user(tenant)))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(put("/api/accounts/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(user(tenant)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""));
        mvc.perform(put("/api/accounts/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(user(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));

        mvc.perform(get("/api/accounts").param("systemCode", "995").with(user(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].code").value("995001"));
        mvc.perform(get("/api/accounts").with(user(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2));
    }

    @Test
    void errorsCarryTheirStableCodes() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        mvc.perform(postJson("/api/accounts", "{\"code\":\"995100\",\"name\":\"A\",\"catalogCode\":\"995\"}")
                        .with(user(tenant)))
                .andExpect(status().isCreated());

        mvc.perform(postJson("/api/accounts", "{\"code\":\"995100\",\"name\":\"B\",\"catalogCode\":\"995\"}")
                        .with(user(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-CODE-TAKEN"));
        mvc.perform(postJson("/api/accounts", "{\"code\":\"997001\",\"name\":\"B\",\"catalogCode\":\"997\"}")
                        .with(user(tenant)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-SYSTEM-ACCOUNT-INVALID"));
        mvc.perform(postJson("/api/accounts", "{\"code\":\"996001\",\"name\":\"B\",\"catalogCode\":\"995\"}")
                        .with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("code"));
        mvc.perform(postJson("/api/accounts", "{\"code\":\"x\",\"name\":\"B\",\"catalogCode\":\"995\"}")
                        .with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(postJson(
                                "/api/accounts",
                                "{\"code\":\"995200\",\"name\":\"B\",\"catalogCode\":\"995\",\"tenantId\":\""
                                        + UUID.randomUUID() + "\"}")
                        .with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));
    }

    @Test
    void parentAndChildErrorsAndBadParametersAreReportedWithTheirCodes() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String parent = idOf(
                mvc.perform(postJson("/api/accounts", "{\"code\":\"995400\",\"name\":\"Cha\",\"catalogCode\":\"995\"}")
                                .with(user(tenant)))
                        .andReturn());
        mvc.perform(postJson(
                                "/api/accounts",
                                "{\"code\":\"9954001\",\"name\":\"Con\",\"catalogCode\":\"995\",\"parentId\":\""
                                        + parent + "\"}")
                        .with(user(tenant)))
                .andExpect(status().isCreated());
        mvc.perform(postJson(
                                "/api/accounts",
                                "{\"code\":\"9955001\",\"name\":\"Sai tiền tố\",\"catalogCode\":\"995\",\"parentId\":\""
                                        + parent + "\"}")
                        .with(user(tenant)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-ACC-PARENT-INVALID"));
        mvc.perform(put("/api/accounts/" + parent)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Cha\",\"status\":\"INACTIVE\"}")
                        .with(user(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-ACC-HAS-ACTIVE-CHILDREN"));
        mvc.perform(get("/api/accounts").param("systemCode", "abc").with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(get("/api/system-accounts").param("level", "9").with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
    }

    @Test
    void anotherTenantSeesNeitherTheAccountNorTheCatalogWithoutPermission() throws Exception {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        String id = idOf(
                mvc.perform(postJson("/api/accounts", "{\"code\":\"995300\",\"name\":\"A\",\"catalogCode\":\"995\"}")
                                .with(user(a)))
                        .andReturn());

        mvc.perform(get("/api/accounts/" + id).with(user(b)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
        mvc.perform(get("/api/accounts").with(user(b)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(0));
        mvc.perform(get("/api/accounts").with(user(a, "masterdata.uom:read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(get("/api/system-accounts").with(user(a, "masterdata.uom:read")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/system-accounts").param("level", "1").with(user(b)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == '995')].name").value("Tài khoản thử HTTP"))
                .andExpect(jsonPath("$[?(@.code == '995')].leaf").value(true));
    }

    private String idOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asString();
    }

    private static RequestPostProcessor user(UUID tenant, String... permissions) {
        return authentication(
                TestPrincipals.user(tenant, UUID.randomUUID(), permissions.length == 0 ? ALL : permissions));
    }
}
