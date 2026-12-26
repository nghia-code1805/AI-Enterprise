package vn.mep.masterdata.internal.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Đề nghị sửa tên, mã số thuế của đối tác đã duyệt (ADR 0069), theo tình huống 22 của {@code docs/phases/bo-sung/data/README.md}: người khác
 * người đề nghị duyệt kèm đăng nhập hai lớp, liên kết bù trừ chặn việc đổi mã số thuế gốc, mỗi đối tác một đề nghị chờ, cách ly tenant.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class PartnerIdentityChangeApiIT {

    private static final String CHANGES = "/api/partner-identity-changes";
    private static final String LINKS = "/api/customer-supplier-links";
    private static final String[] MAKER = {
        "masterdata.customer:read", "masterdata.customer:create", "masterdata.customer:update",
        "masterdata.supplier:read", "masterdata.supplier:create", "masterdata.supplier:update"
    };
    private static final String[] APPROVER = {
        "masterdata.customer:read",
        "masterdata.customer:approve",
        "masterdata.supplier:read",
        "masterdata.supplier:approve"
    };
    private static final String[] LINKER = {
        "masterdata.customer-supplier-link:read",
        "masterdata.customer-supplier-link:create",
        "masterdata.customer-supplier-link:approve",
        "masterdata.customer-supplier-link:update"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    private final UUID tenant = TenantFixtures.newTenant();
    private final RequestPostProcessor maker = user(MAKER);
    private final RequestPostProcessor approver = user(APPROVER);

    @Test
    void theRootOfTheTaxCodeChangesOnlyAfterTheNettingLinkIsClosed() throws Exception {
        String customer = active("customers", "KH-K", "0101234567");
        String supplier = active("suppliers", "NCC-K", "0101234567");
        String link = LINKS + "/"
                + idOf(mvc.perform(postJson(
                                        LINKS,
                                        "{\"customerId\":\"" + customer + "\",\"supplierId\":\"" + supplier
                                                + "\",\"effectiveFrom\":\"2026-01-01\"}")
                                .with(user(LINKER)))
                        .andExpect(status().isCreated())
                        .andReturn());

        String branch = idOf(request("customers", customer, "Công ty KH-K", "\"0101234567-001\"")
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.partnerKind").value("CUSTOMER"))
                .andExpect(jsonPath("$.partnerId").value(customer))
                .andExpect(jsonPath("$.previousTaxCode").value("0101234567"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn());
        assertPartner("customers", customer, "Công ty KH-K", "0101234567");
        decide(branch, "approve", "{}", approver)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        assertPartner("customers", customer, "Công ty KH-K", "0101234567-001");

        request("customers", customer, "Công ty KH-K", "\"0109876543\"")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-IN-USE"))
                .andExpect(jsonPath("$.detail").value(containsString("liên kết bù trừ")));
        mvc.perform(postJson(link + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(LINKER)))
                .andExpect(status().isOk());
        request("suppliers", supplier, "Công ty NCC-K", "null")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-IN-USE"));
        mvc.perform(postJson(link + "/deactivate", "{}")
                        .header("If-Match", etagOf(link, user(LINKER)))
                        .with(user(LINKER)))
                .andExpect(status().isOk());

        String moved = idOf(request("customers", customer, "Công ty K mới", "\"0109876543\"")
                .andExpect(status().isCreated())
                .andReturn());
        decide(moved, "approve", "{\"note\":\"Đã xem đăng ký kinh doanh\"}", approver)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decisionNote").value("Đã xem đăng ký kinh doanh"));
        assertPartner("customers", customer, "Công ty K mới", "0109876543");
        assertThat(count("select count(*) from plt.change_feed where topic = 'md.customer' and entity_id = '" + customer
                        + "'"))
                .isPositive();
    }

    @Test
    void theRequesterCannotDecideAndApprovalNeedsTwoFactorLogin() throws Exception {
        String supplier = active("suppliers", "NCC-1", "0101234567");
        UUID both = UUID.randomUUID();
        RequestPostProcessor requester = authentication(TestPrincipals.user(
                tenant, both, "masterdata.supplier:read", "masterdata.supplier:update", "masterdata.supplier:approve"));
        String change = idOf(mvc.perform(postJson(
                                "/api/suppliers/" + supplier + "/identity-changes",
                                body("Công ty mới", "\"0101234567\""))
                        .with(requester))
                .andExpect(status().isCreated())
                .andReturn());

        for (String action : new String[] {"approve", "reject"}) {
            decide(change, action, "{\"note\":\"Tự quyết đề nghị của mình\"}", requester)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("MEP-MD-SELF-APPROVAL"));
        }
        decide(
                        change,
                        "approve",
                        "{}",
                        authentication(TestPrincipals.userWithoutMfa(tenant, UUID.randomUUID(), APPROVER)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        // Người duyệt khách hàng không quyết được đề nghị của nhà cung cấp, và không thấy nó.
        RequestPostProcessor customerSide = user("masterdata.customer:approve", "masterdata.customer:update");
        mvc.perform(postJson(CHANGES + "/" + change + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(customerSide))
                .andExpect(status().isForbidden());
        mvc.perform(get(CHANGES + "/" + change).with(customerSide)).andExpect(status().isNotFound());
        mvc.perform(get(CHANGES).with(customerSide))
                .andExpect(jsonPath("$.totalItems").value(0));
        mvc.perform(get(CHANGES + "?status=PENDING&partnerId=" + supplier).with(approver))
                .andExpect(jsonPath("$.totalItems").value(1));
        RequestPostProcessor stranger =
                authentication(TestPrincipals.user(TenantFixtures.TENANT_B, UUID.randomUUID(), APPROVER));
        mvc.perform(get(CHANGES + "/" + change).with(stranger)).andExpect(status().isNotFound());

        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        tenant,
                        "update md.partner_identity_change set status = 'APPROVED', decided_by = created_by,"
                                + " decided_at = now() where id = '" + change + "'"))
                .isEqualTo("23514");
        assertPartner("suppliers", supplier, "Công ty NCC-1", "0101234567");
    }

    @Test
    void oneChangeWaitsPerPartnerAndEveryEndOfItIsFinal() throws Exception {
        String customer = active("customers", "KH-1", "0101234567");
        active("customers", "KH-2", "0109876543");
        request("customers", customer, "Công ty KH-1", "\"0101234567\"")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("name"));
        mvc.perform(postJson(
                                "/api/customers/" + customer + "/identity-changes",
                                body("Tên mới", "\"0101234567\"").replace("Đổi đăng ký kinh doanh", "ngắn"))
                        .with(maker))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("reason"));
        request("customers", customer, "Công ty KH-1", "\"0109876543\"")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-TAX-CODE-TAKEN"));

        String first = idOf(request("customers", customer, "Tên mới", "\"0101234567\"")
                .andExpect(status().isCreated())
                .andReturn());
        request("customers", customer, "Tên khác", "\"0101234567\"")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-IDENTITY-CHANGE-PENDING"));
        decide(first, "reject", "{\"note\":\"ngắn\"}", approver).andExpect(status().isBadRequest());
        decide(first, "reject", "{\"note\":\"Chưa có đăng ký kinh doanh mới\"}", approver)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        decide(first, "approve", "{}", approver)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-INVALID-STATE"));

        String second = idOf(request("customers", customer, "Tên mới", "\"0101234567\"")
                .andExpect(status().isCreated())
                .andReturn());
        decide(second, "cancel", "{}", user(MAKER)).andExpect(status().isForbidden());
        decide(second, "cancel", "{}", maker)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // Thông tin đổi bằng đường khác trong lúc chờ: không ghi đè.
        String third = idOf(request("customers", customer, "Tên mới", "\"0101234567\"")
                .andExpect(status().isCreated())
                .andReturn());
        TenantFixtures.asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("update md.customer set name = 'Tên thứ ba' where id = :id")
                        .param("id", UUID.fromString(customer))
                        .update()));
        decide(third, "approve", "{}", approver)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-IDENTITY-CHANGE-STALE"));

        String draft = draft("customers", "KH-3", "0101111111");
        request("customers", draft, "Tên mới", "null")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-INVALID-STATE"));
    }

    private ResultActions request(String path, String partner, String name, String taxCode) throws Exception {
        return mvc.perform(postJson("/api/" + path + "/" + partner + "/identity-changes", body(name, taxCode))
                .with(maker));
    }

    private static String body(String name, String taxCode) {
        return "{\"name\":\"" + name + "\",\"taxCode\":" + taxCode + ",\"reason\":\"Đổi đăng ký kinh doanh\"}";
    }

    private ResultActions decide(String change, String action, String body, RequestPostProcessor user)
            throws Exception {
        String uri = CHANGES + "/" + change;
        return mvc.perform(postJson(uri + "/" + action, body)
                .header("If-Match", etagOf(uri, approver))
                .with(user));
    }

    private void assertPartner(String path, String id, String name, String taxCode) throws Exception {
        mvc.perform(get("/api/" + path + "/" + id).with(maker))
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.taxCode").value(taxCode));
    }

    private String draft(String path, String code, String taxCode) throws Exception {
        return idOf(mvc.perform(postJson(
                                "/api/" + path,
                                "{\"code\":\"" + code + "\",\"name\":\"Công ty " + code + "\",\"taxCode\":\"" + taxCode
                                        + "\",\"paymentTermDays\":30}")
                        .with(maker))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private String active(String path, String code, String taxCode) throws Exception {
        String id = draft(path, code, taxCode);
        mvc.perform(postJson("/api/" + path + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(approver))
                .andExpect(status().isOk());
        return id;
    }

    private String etagOf(String uri, RequestPostProcessor user) throws Exception {
        return Objects.requireNonNull(
                mvc.perform(get(uri).with(user)).andReturn().getResponse().getHeader("ETag"));
    }

    private long count(String sql) {
        return AsTenantUser.count(MepPostgres.APP, tenant, sql);
    }

    private String idOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asString();
    }

    private RequestPostProcessor user(String... permissions) {
        return authentication(TestPrincipals.user(tenant, UUID.randomUUID(), permissions));
    }
}
