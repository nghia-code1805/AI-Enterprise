package vn.mep.masterdata.internal;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Dữ liệu chủ qua HTTP (ADR 0028): tổ chức, đơn vị tính, kho, vị trí. Hợp đồng chung của ADR 0014 (mã lỗi, {@code ETag} và
 * {@code If-Match}, kiểm dữ liệu vào, field lạ) và quyền ở service. Mỗi request tự gắn người gọi bằng {@code authentication(...)}.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class MasterDataApiIT {

    private static final String[] ADMIN = {
        "masterdata.org-unit:read", "masterdata.org-unit:create", "masterdata.org-unit:update",
        "masterdata.uom:read", "masterdata.uom:create", "masterdata.uom:update",
        "masterdata.warehouse:read", "masterdata.warehouse:create", "masterdata.warehouse:update",
        "masterdata.location:read", "masterdata.location:create", "masterdata.location:update"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Test
    void orgUnitsAreCreatedReadAndEditedWithEtags() throws Exception {
        UUID tenant = TenantFixtures.newTenant();

        MvcResult created = mvc.perform(postJson(
                                "/api/org-units",
                                "{\"code\":\"PN1\",\"name\":\" Công ty A \",\"unitType\":\"LEGAL_ENTITY\",\"taxCode\":\"0101234567\",\"address\":\" Hà Nội \",\"phone\":\"\"}")
                        .with(admin(tenant)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.name").value("Công ty A"))
                .andExpect(jsonPath("$.address").value("Hà Nội"))
                .andExpect(jsonPath("$.phone").doesNotExist())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn();
        String id = idOf(created);

        mvc.perform(get("/api/org-units/" + id).with(admin(tenant)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.code").value("PN1"));
        String update = "{\"name\":\"Công ty A (mới)\",\"taxCode\":\"0101234567\",\"status\":\"ACTIVE\"}";
        mvc.perform(put("/api/org-units/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(admin(tenant)))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("MEP-API-PRECONDITION-REQUIRED"));
        mvc.perform(put("/api/org-units/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(admin(tenant)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.name").value("Công ty A (mới)"));
        mvc.perform(put("/api/org-units/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(admin(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));
        mvc.perform(get("/api/org-units").with(admin(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].code").value("PN1"));
    }

    @Test
    void badInputGetsItsOwnCodes() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String legal = "{\"code\":\"PN1\",\"name\":\"A\",\"unitType\":\"LEGAL_ENTITY\"}";
        mvc.perform(postJson("/api/org-units", legal).with(admin(tenant))).andExpect(status().isCreated());

        mvc.perform(postJson("/api/org-units", legal).with(admin(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-CODE-TAKEN"));
        mvc.perform(postJson("/api/org-units", "{\"code\":\"co dau cach\",\"name\":\"\",\"unitType\":\"BRANCH\"}")
                        .with(admin(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[?(@.field=='code')]").exists())
                .andExpect(jsonPath("$.errors[?(@.field=='name')]").exists());
        mvc.perform(postJson(
                                "/api/org-units",
                                "{\"code\":\"PN2\",\"name\":\"B\",\"unitType\":\"LEGAL_ENTITY\",\"taxCode\":\"12AB\"}")
                        .with(admin(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field=='taxCode')]").exists());
        mvc.perform(postJson("/api/uoms", "{\"code\":\"cai\",\"name\":\"Cái\"}").with(admin(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field=='decimals')]").exists());
        mvc.perform(postJson("/api/org-units", "{\"code\":\"CN1\",\"name\":\"Chi nhánh\",\"unitType\":\"BRANCH\"}")
                        .with(admin(tenant)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-MD-PARENT-INVALID"));
        mvc.perform(postJson(
                                "/api/org-units",
                                "{\"code\":\"PN9\",\"name\":\"A\",\"unitType\":\"LEGAL_ENTITY\",\"tenantId\":\""
                                        + UUID.randomUUID() + "\"}")
                        .with(admin(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));
        mvc.perform(get("/api/org-units/" + UUID.randomUUID()).with(admin(tenant)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
    }

    @Test
    void permissionsAreEnforcedAndOtherTenantsSeeNothing() throws Exception {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        String id = idOf(mvc.perform(
                        postJson("/api/org-units", "{\"code\":\"RIENG\",\"name\":\"A\",\"unitType\":\"LEGAL_ENTITY\"}")
                                .with(admin(a)))
                .andReturn());

        mvc.perform(get("/api/org-units").with(as(a, "masterdata.uom:read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(postJson("/api/org-units", "{\"code\":\"X\",\"name\":\"X\",\"unitType\":\"LEGAL_ENTITY\"}")
                        .with(as(a, "masterdata.org-unit:read")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/org-units/" + id).with(admin(b))).andExpect(status().isNotFound());
        mvc.perform(get("/api/org-units").with(admin(b)))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void uomsHaveAUniqueCodeAndBoundedDecimals() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        MvcResult created = mvc.perform(postJson("/api/uoms", "{\"code\":\"kg\",\"name\":\"Ki-lô-gam\",\"decimals\":3}")
                        .with(admin(tenant)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.decimals").value(3))
                .andReturn();

        mvc.perform(postJson("/api/uoms", "{\"code\":\"kg\",\"name\":\"Trùng\",\"decimals\":0}")
                        .with(admin(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-CODE-TAKEN"));
        mvc.perform(postJson("/api/uoms", "{\"code\":\"cai\",\"name\":\"Cái\",\"decimals\":5}")
                        .with(admin(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field=='decimals')]").exists());
        mvc.perform(put("/api/uoms/" + idOf(created))
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ki-lô-gam\",\"decimals\":2,\"status\":\"INACTIVE\"}")
                        .with(admin(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.decimals").value(2));
    }

    @Test
    void warehousesAndLocationsWorkEndToEnd() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String legal = idOf(
                mvc.perform(postJson("/api/org-units", "{\"code\":\"PN\",\"name\":\"A\",\"unitType\":\"LEGAL_ENTITY\"}")
                                .with(admin(tenant)))
                        .andReturn());
        String warehouse = idOf(mvc.perform(postJson(
                                "/api/warehouses",
                                "{\"code\":\"KHO1\",\"name\":\"Kho một\",\"warehouseType\":\"STANDARD\",\"orgUnitId\":\""
                                        + legal + "\",\"address\":\"  \"}")
                        .with(admin(tenant)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.address").doesNotExist())
                .andReturn());
        String zone = idOf(mvc.perform(postJson(
                                "/api/locations",
                                "{\"warehouseId\":\"" + warehouse
                                        + "\",\"code\":\"A\",\"name\":\"Khu A\",\"locationType\":\"ZONE\"}")
                        .with(admin(tenant)))
                .andExpect(status().isCreated())
                .andReturn());
        mvc.perform(postJson(
                                "/api/locations",
                                "{\"warehouseId\":\"" + warehouse + "\",\"code\":\"A-01\",\"name\":\"Kệ\","
                                        + "\"locationType\":\"RACK\",\"parentId\":\"" + zone + "\"}")
                        .with(admin(tenant)))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/locations?warehouseId=" + warehouse).with(admin(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2));
        mvc.perform(get("/api/locations?warehouseId=" + UUID.randomUUID()).with(admin(tenant)))
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(postJson(
                                "/api/warehouses",
                                "{\"code\":\"KHO2\",\"name\":\"Kho hai\",\"warehouseType\":\"STANDARD\",\"orgUnitId\":\""
                                        + UUID.randomUUID() + "\"}")
                        .with(admin(tenant)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-MD-REFERENCE-INACTIVE"));
    }

    // ---------------------------------------------------------------- công cụ

    private String idOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asString();
    }

    private static RequestPostProcessor admin(UUID tenant) {
        return as(tenant, ADMIN);
    }

    private static RequestPostProcessor as(UUID tenant, String... permissions) {
        return authentication(TestPrincipals.newUser(tenant, permissions));
    }
}
