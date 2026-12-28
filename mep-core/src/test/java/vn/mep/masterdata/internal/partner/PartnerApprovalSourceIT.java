package vn.mep.masterdata.internal.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Năm việc chờ duyệt của danh mục trong hàng chờ chung (ADR 0073, TK-211): người khác thấy, người lập không thấy, duyệt xong thì hết. */
@MepIntegrationTest
@AutoConfigureMockMvc
class PartnerApprovalSourceIT {

    private static final String[] EVERYTHING = {
        "masterdata.customer:read",
        "masterdata.customer:create",
        "masterdata.customer:update",
        "masterdata.customer:approve",
        "masterdata.supplier:read",
        "masterdata.supplier:create",
        "masterdata.supplier:update",
        "masterdata.supplier:approve",
        "masterdata.customer-supplier-link:read",
        "masterdata.customer-supplier-link:create",
        "masterdata.customer-supplier-link:approve",
        "masterdata.customer-credit-limit:update",
        "masterdata.customer-credit-limit:approve"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    private UUID tenant = UUID.randomUUID();
    private final UUID makerId = UUID.randomUUID();
    private RequestPostProcessor maker = authentication(TestPrincipals.user(tenant, makerId, EVERYTHING));
    private RequestPostProcessor approver = authentication(TestPrincipals.newUser(tenant, EVERYTHING));

    /** Chạy sau khi context đã migrate: khởi tạo ở trường thì hỏng khi lớp này chạy đầu tiên. */
    @BeforeEach
    void newTenant() {
        tenant = TenantFixtures.newTenant();
        maker = authentication(TestPrincipals.user(tenant, makerId, EVERYTHING));
        approver = authentication(TestPrincipals.newUser(tenant, EVERYTHING));
    }

    @Test
    void theFiveMasterDataRequestsShowUpForOthersAndLeaveOnceDecided() throws Exception {
        String customer = create("/api/customers", partner("KH-1", "0101234567"));
        String supplier = create("/api/suppliers", partner("NCC-1", "0101234567"));
        assertThat(inbox(approver)).containsExactly("CUSTOMER " + customer, "SUPPLIER " + supplier);
        assertThat(inbox(maker)).as("người lập không tự duyệt").isEmpty();

        approve("/api/customers/" + customer);
        approve("/api/suppliers/" + supplier);
        assertThat(inbox(approver)).isEmpty();

        String link = create(
                "/api/customer-supplier-links",
                "{\"customerId\":\"" + customer + "\",\"supplierId\":\"" + supplier
                        + "\",\"effectiveFrom\":\"2026-01-01\"}");
        String identity = create(
                "/api/customers/" + customer + "/identity-changes",
                "{\"name\":\"Tên mới\",\"taxCode\":\"0101234567\",\"reason\":\"Đổi đăng ký kinh doanh\"}");
        String supplierIdentity = create(
                "/api/suppliers/" + supplier + "/identity-changes",
                "{\"name\":\"Tên mới\",\"taxCode\":\"0101234567\",\"reason\":\"Đổi đăng ký kinh doanh\"}");
        String location = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                                "/api/customers/" + customer + "/credit-limit")
                        .header("If-Match", etag("/api/customers/" + customer))
                        .contentType("application/json")
                        .content("{\"creditLimit\":\"5000000\",\"reason\":\"Khách mua nhiều hơn năm trước\"}")
                        .with(maker))
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getHeader("Location");
        String limit = location.substring(location.lastIndexOf('/') + 1);

        assertThat(inbox(approver))
                .containsExactly(
                        "CUSTOMER_SUPPLIER_LINK " + link,
                        "PARTNER_IDENTITY_CHANGE " + identity,
                        "PARTNER_IDENTITY_CHANGE " + supplierIdentity,
                        "CUSTOMER_CREDIT_LIMIT_CHANGE " + limit);
        mvc.perform(get("/api/approvals/inbox").with(approver))
                .andExpect(jsonPath("$.items[3].amount").value("5000000"))
                .andExpect(jsonPath("$.items[3].party.kind").value("CUSTOMER"))
                .andExpect(jsonPath("$.items[3].party.id").value(customer))
                .andExpect(jsonPath("$.items[3].requestedBy").value(makerId.toString()))
                .andExpect(jsonPath("$.items[2].party.kind").value("SUPPLIER"));
        assertThat(inbox(maker)).isEmpty();
        // Chỉ thấy việc mình có quyền duyệt.
        assertThat(inbox(authentication(TestPrincipals.newUser(tenant, "masterdata.supplier:approve"))))
                .containsExactly("PARTNER_IDENTITY_CHANGE " + supplierIdentity);

        approve("/api/customer-supplier-links/" + link);
        approve("/api/partner-identity-changes/" + identity);
        approve("/api/partner-identity-changes/" + supplierIdentity);
        approve("/api/customer-credit-limit-changes/" + limit);
        assertThat(inbox(approver)).isEmpty();
    }

    /** Ai đã sửa bản nháp thì không duyệt được, nên cũng không thấy ở hàng chờ. */
    @Test
    void whoeverEditedTheDraftDoesNotSeeIt() throws Exception {
        String customer = create("/api/customers", partner("KH-2", "0209876543"));
        RequestPostProcessor editor = authentication(TestPrincipals.newUser(tenant, EVERYTHING));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                                "/api/customers/" + customer)
                        .header("If-Match", etag("/api/customers/" + customer))
                        .contentType("application/json")
                        .content("{\"name\":\"Tên sửa\",\"taxCode\":\"0209876543\",\"paymentTermDays\":30}")
                        .with(editor))
                .andExpect(status().isOk());
        assertThat(inbox(editor)).isEmpty();
        assertThat(inbox(approver)).containsExactly("CUSTOMER " + customer);
    }

    private static String partner(String code, String taxCode) {
        return "{\"code\":\"" + code + "\",\"name\":\"Công ty " + code + "\",\"taxCode\":\"" + taxCode
                + "\",\"paymentTermDays\":30}";
    }

    private String create(String uri, String body) throws Exception {
        return json.readTree(mvc.perform(postJson(uri, body).with(maker))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
    }

    private void approve(String uri) throws Exception {
        MockHttpServletRequestBuilder request = postJson(uri + "/approve", "{}").header("If-Match", etag(uri));
        mvc.perform(request.with(approver)).andExpect(status().isOk());
    }

    private String etag(String uri) throws Exception {
        return mvc.perform(get(uri).with(maker)).andReturn().getResponse().getHeader("ETag");
    }

    /** Hàng chờ dạng "loại id", theo thứ tự trả về. */
    private List<String> inbox(RequestPostProcessor user) throws Exception {
        JsonNode body = json.readTree(mvc.perform(get("/api/approvals/inbox").with(user))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        List<String> items = new ArrayList<>();
        body.get("items")
                .forEach(item -> items.add(
                        item.get("type").asString() + " " + item.get("id").asString()));
        return items;
    }
}
