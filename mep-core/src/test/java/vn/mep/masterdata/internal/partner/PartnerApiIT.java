package vn.mep.masterdata.internal.partner;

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
 * Khách hàng và nhà cung cấp qua HTTP (ADR 0028): duyệt bởi người khác, {@code If-Match} ở mọi thao tác đổi trạng thái, mã lỗi
 * {@code MEP-MD-*}, kiểm dữ liệu vào, hàng chờ duyệt, tiền ra dạng chuỗi.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class PartnerApiIT {

    private static final String[] MAKER = {
        "masterdata.customer:read", "masterdata.customer:create", "masterdata.customer:update",
        "masterdata.supplier:read", "masterdata.supplier:create", "masterdata.supplier:update"
    };
    private static final String[] APPROVER = {
        "masterdata.customer:read", "masterdata.customer:approve",
        "masterdata.supplier:read", "masterdata.supplier:approve"
    };

    private static final String[] CANCELLER = {"masterdata.customer:read", "masterdata.customer:cancel"};
    private static final String[] LIMIT_SETTER = {"masterdata.customer:read", "masterdata.customer-credit-limit:update"
    };
    private static final String[] LIMIT_APPROVER = {
        "masterdata.customer:read", "masterdata.customer-credit-limit:approve"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Test
    void aCustomerIsCreatedAsDraftAndApprovedByAnotherUserWithIfMatch() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        UUID approver = UUID.randomUUID();

        MvcResult created = mvc.perform(postJson(
                                "/api/customers",
                                "{\"code\":\"KH001\",\"name\":\" Công ty A \",\"taxCode\":\" 0101234567 \","
                                        + "\"paymentTermDays\":30}")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.name").value("Công ty A"))
                .andExpect(jsonPath("$.taxCode").value("0101234567"))
                .andExpect(jsonPath("$.creditLimit").value("0"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.approvedBy").doesNotExist())
                .andReturn();
        String id = idOf(created);

        mvc.perform(postJson("/api/customers/" + id + "/approve", "{}").with(user(tenant, approver, APPROVER)))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.code").value("MEP-API-PRECONDITION-REQUIRED"));
        mvc.perform(postJson("/api/customers/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, maker, APPROVER)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-MD-SELF-APPROVAL"));
        mvc.perform(postJson("/api/customers/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, approver, APPROVER)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.approvedBy").value(approver.toString()));
        mvc.perform(postJson("/api/customers/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(user(tenant, approver, APPROVER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-INVALID-STATE"));
        mvc.perform(postJson("/api/customers/" + id + "/deactivate", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));
        mvc.perform(postJson("/api/customers/" + id + "/deactivate", "{}")
                        .header("If-Match", "\"1\"")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));
        mvc.perform(postJson("/api/customers/" + id + "/reactivate", "{}")
                        .header("If-Match", "\"2\"")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void editingAndTheDraftQueueWork() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        String id =
                idOf(mvc.perform(postJson("/api/customers", "{\"code\":\"KH010\",\"name\":\"A\",\"paymentTermDays\":0}")
                                .with(user(tenant, maker, MAKER)))
                        .andReturn());
        mvc.perform(postJson("/api/customers", "{\"code\":\"KH011\",\"name\":\"B\",\"paymentTermDays\":0}")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isCreated());
        mvc.perform(postJson("/api/customers/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, UUID.randomUUID(), APPROVER)))
                .andExpect(status().isOk());

        String update = "{\"name\":\"A\",\"paymentTermDays\":15}";
        mvc.perform(put("/api/customers/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(put("/api/customers/" + id)
                        .header("If-Match", "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.paymentTermDays").value(15));
        // đã duyệt thì tên không sửa được
        mvc.perform(put("/api/customers/" + id)
                        .header("If-Match", "\"2\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"A mới\",\"paymentTermDays\":15}")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-FIELD-LOCKED"));

        mvc.perform(get("/api/customers?status=DRAFT").with(user(tenant, maker, MAKER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].code").value("KH011"));
        mvc.perform(get("/api/customers").with(user(tenant, maker, MAKER)))
                .andExpect(jsonPath("$.items.length()").value(2));
        mvc.perform(get("/api/customers?status=KHONG_CO").with(user(tenant, maker, MAKER)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void badInputGetsItsOwnCodes() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        mvc.perform(postJson("/api/customers", body("KH020", "\"0101234567\"", "0"))
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isCreated());

        mvc.perform(postJson("/api/customers", body("kh020", "\"0109999999\"", "0"))
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-CODE-TAKEN"));
        mvc.perform(postJson("/api/customers", body("KH021", "\"0101234567\"", "0"))
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-TAX-CODE-TAKEN"));
        assertInvalid(tenant, maker, body("KH030", "\"12AB\"", "0"), "taxCode");
        assertInvalid(tenant, maker, body("KH033", "null", "366"), "paymentTermDays");
        assertInvalid(tenant, maker, "{\"code\":\"KH034\",\"name\":\"A\"}", "paymentTermDays");
        mvc.perform(postJson(
                                "/api/customers",
                                "{\"status\":\"ACTIVE\",\"code\":\"KH035\",\"name\":\"A\",\"paymentTermDays\":0}")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));
        // hạn mức không đi qua tạo khách hàng: có riêng đường và quyền riêng
        mvc.perform(postJson(
                                "/api/customers",
                                "{\"code\":\"KH036\",\"name\":\"A\",\"paymentTermDays\":0,\"creditLimit\":\"1\"}")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));
    }

    @Test
    void aWrongDraftIsCancelledOverHttp() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        String id = idOf(mvc.perform(postJson("/api/customers", body("KH090", "\"0104444444\"", "0"))
                        .with(user(tenant, maker, MAKER)))
                .andReturn());

        mvc.perform(postJson("/api/customers/" + id + "/cancel", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isForbidden());
        mvc.perform(postJson("/api/customers/" + id + "/cancel", "{}").with(user(tenant, maker, CANCELLER)))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(postJson("/api/customers/" + id + "/cancel", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, maker, CANCELLER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(postJson("/api/customers/" + id + "/approve", "{}")
                        .header("If-Match", "\"1\"")
                        .with(user(tenant, UUID.randomUUID(), APPROVER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-INVALID-STATE"));
        // mã số thuế được nhả
        mvc.perform(postJson("/api/customers", body("KH091", "\"0104444444\"", "0"))
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/customers?status=CANCELLED").with(user(tenant, maker, MAKER)))
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void theCreditLimitIsSetOnItsOwnEndpointWithItsOwnPermission() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        UUID approver = UUID.randomUUID();
        String id = idOf(mvc.perform(
                        postJson("/api/customers", body("KH092", "null", "0")).with(user(tenant, maker, MAKER)))
                .andReturn());
        String raise = "{\"creditLimit\":\"50000000\",\"reason\":\"Khách lâu năm, tăng đơn hàng\"}";

        mvc.perform(put("/api/customers/" + id + "/credit-limit")
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(raise)
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/customers/" + id + "/credit-limit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(raise)
                        .with(user(tenant, maker, LIMIT_SETTER)))
                .andExpect(status().isPreconditionRequired());
        // tăng mà thiếu lý do
        mvc.perform(put("/api/customers/" + id + "/credit-limit")
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"creditLimit\":\"50000000\"}")
                        .with(user(tenant, maker, LIMIT_SETTER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("reason"));
        // tăng hạn mức: 202, đề nghị chờ duyệt, hạn mức chưa đổi (ADR 0050)
        MvcResult accepted = mvc.perform(put("/api/customers/" + id + "/credit-limit")
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(raise)
                        .with(user(tenant, maker, LIMIT_SETTER)))
                .andExpect(status().isAccepted())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(header().string(
                                "Location", org.hamcrest.Matchers.startsWith("/api/customer-credit-limit-changes/")))
                .andExpect(jsonPath("$.creditLimit").value("0"))
                .andReturn();
        String changeUri = accepted.getResponse().getHeader("Location");
        mvc.perform(put("/api/customers/" + id + "/credit-limit")
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(raise)
                        .with(user(tenant, maker, LIMIT_SETTER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-CREDIT-LIMIT-CHANGE-PENDING"));

        mvc.perform(get(changeUri).with(user(tenant, maker, LIMIT_SETTER)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.previousLimit").value("0"))
                .andExpect(jsonPath("$.requestedLimit").value("50000000"))
                .andExpect(jsonPath("$.requestedBy").value(maker.toString()));
        mvc.perform(get("/api/customer-credit-limit-changes?status=PENDING&customerId=" + id)
                        .with(user(tenant, approver, LIMIT_APPROVER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(postJson(changeUri + "/approve", "{}").with(user(tenant, approver, LIMIT_APPROVER)))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(postJson(changeUri + "/approve", "{\"note\":\"Đồng ý\"}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, approver, LIMIT_APPROVER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.decidedBy").value(approver.toString()))
                .andExpect(jsonPath("$.decisionNote").value("Đồng ý"));
        mvc.perform(get("/api/customers/" + id).with(user(tenant, maker, MAKER)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.creditLimit").value("50000000"));

        // giảm hạn mức có hiệu lực ngay, không cần lý do
        mvc.perform(put("/api/customers/" + id + "/credit-limit")
                        .header("If-Match", "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"creditLimit\":\"20000000\"}")
                        .with(user(tenant, maker, LIMIT_SETTER)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.creditLimit").value("20000000"));
        for (String bad : new String[] {"{\"creditLimit\":\"-1\"}", "{\"creditLimit\":\"1.5\"}", "{}"}) {
            mvc.perform(put("/api/customers/" + id + "/credit-limit")
                            .header("If-Match", "\"2\"")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(bad)
                            .with(user(tenant, maker, LIMIT_SETTER)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        }
    }

    @Test
    void suppliersFollowTheSameFlowWithARating() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        String id = idOf(mvc.perform(postJson(
                                "/api/suppliers",
                                "{\"code\":\"NCC001\",\"name\":\"Nhà cung cấp A\",\"paymentTermDays\":45,\"rating\":4}")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.rating").value(4))
                .andReturn());

        mvc.perform(postJson(
                                "/api/suppliers",
                                "{\"code\":\"NCC002\",\"name\":\"B\",\"paymentTermDays\":0,\"rating\":6}")
                        .with(user(tenant, maker, MAKER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field=='rating')]").exists());
        mvc.perform(postJson("/api/suppliers/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, maker, APPROVER)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-MD-SELF-APPROVAL"));
        mvc.perform(postJson("/api/suppliers/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, UUID.randomUUID(), APPROVER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void permissionsAreEnforcedAndOtherTenantsSeeNothing() throws Exception {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        String id = idOf(mvc.perform(
                        postJson("/api/customers", body("RIENG", "null", "0")).with(user(a, maker, MAKER)))
                .andReturn());

        mvc.perform(get("/api/customers").with(user(a, maker, "masterdata.supplier:read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(postJson("/api/customers/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(a, UUID.randomUUID(), MAKER)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/customers/" + id).with(user(b, maker, MAKER))).andExpect(status().isNotFound());
        mvc.perform(get("/api/suppliers").with(user(b, maker, MAKER)))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    private void assertInvalid(UUID tenant, UUID maker, String body, String field) throws Exception {
        mvc.perform(postJson("/api/customers", body).with(user(tenant, maker, MAKER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[?(@.field=='" + field + "')]").exists());
    }

    /** Thân tạo khách hàng; {@code taxCode} truyền sẵn dạng JSON ({@code null} hoặc chuỗi có nháy). */
    private static String body(String code, String taxCode, String paymentTermDays) {
        return "{\"code\":\"" + code + "\",\"name\":\"Khách " + code + "\",\"taxCode\":" + taxCode
                + ",\"paymentTermDays\":" + paymentTermDays + "}";
    }

    private String idOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asString();
    }

    private static RequestPostProcessor user(UUID tenant, UUID user, String... permissions) {
        return authentication(TestPrincipals.user(tenant, user, permissions));
    }
}
