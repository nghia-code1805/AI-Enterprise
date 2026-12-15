package vn.mep.masterdata.internal.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Liên kết bù trừ khách hàng – nhà cung cấp qua HTTP (mục 3, ADR 0028 mục "Cập nhật 2026-12-15"): chỉ nối hai bên đang dùng cùng
 * mã số thuế gốc, mỗi bên tối đa một liên kết mở, người khác người đề nghị duyệt, {@code If-Match} ở mọi thao tác đổi trạng thái,
 * gợi ý theo mã số thuế, cách ly tenant và quyền.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class CustomerSupplierLinkApiIT {

    private static final String LINKS = "/api/customer-supplier-links";

    private static final String[] PARTNER_MAKER = {"masterdata.customer:create", "masterdata.supplier:create"};
    private static final String[] PARTNER_APPROVER = {"masterdata.customer:approve", "masterdata.supplier:approve"};
    private static final String[] LINK_MAKER = {
        "masterdata.customer-supplier-link:read",
        "masterdata.customer-supplier-link:create",
        "masterdata.customer-supplier-link:cancel"
    };
    private static final String[] LINK_APPROVER = {
        "masterdata.customer-supplier-link:read",
        "masterdata.customer-supplier-link:approve",
        "masterdata.customer-supplier-link:update"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Test
    void aLinkIsSuggestedProposedApprovedByAnotherUserAndDeactivated() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        UUID approver = UUID.randomUUID();
        String customer = activeCustomer(tenant, "KH-L1", "0109990001");
        String supplier = activeSupplier(tenant, "NCC-L1", "0109990001-001");
        activeSupplier(tenant, "NCC-L1X", "0109990002");

        mvc.perform(get(LINKS + "/suggestions").with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].customerId").value(customer))
                .andExpect(jsonPath("$.items[0].supplierId").value(supplier))
                .andExpect(jsonPath("$.items[0].supplierCode").value("NCC-L1"))
                .andExpect(jsonPath("$.items[0].taxCode").value("0109990001"));

        MvcResult created = mvc.perform(
                        postJson(LINKS, linkBody(customer, supplier)).with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.taxCode").value("0109990001"))
                .andExpect(jsonPath("$.effectiveFrom").value("2026-01-01"))
                .andExpect(jsonPath("$.note").value("Biên bản thỏa thuận số 01"))
                .andReturn();
        String id = idOf(created);

        mvc.perform(postJson(LINKS, linkBody(customer, supplier)).with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-LINK-EXISTS"));
        mvc.perform(get(LINKS + "/suggestions").with(user(tenant, maker, LINK_MAKER)))
                .andExpect(jsonPath("$.totalItems").value(0));

        mvc.perform(postJson(LINKS + "/" + id + "/approve", "{}").with(user(tenant, approver, LINK_APPROVER)))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(postJson(LINKS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, maker, LINK_APPROVER)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-MD-SELF-APPROVAL"));
        mvc.perform(postJson(LINKS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, approver, LINK_APPROVER)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.approvedBy").value(approver.toString()));
        mvc.perform(postJson(LINKS + "/" + id + "/cancel", "{}")
                        .header("If-Match", "\"1\"")
                        .with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-INVALID-STATE"));

        mvc.perform(get(LINKS)
                        .param("status", "ACTIVE")
                        .param("customerId", customer)
                        .with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id));

        mvc.perform(postJson(LINKS + "/" + id + "/deactivate", "{}")
                        .header("If-Match", "\"1\"")
                        .with(user(tenant, approver, LINK_APPROVER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));

        // Ngừng là cuối đường: nối lại là đề nghị mới, đề nghị lập sai thì hủy.
        MvcResult again = mvc.perform(
                        postJson(LINKS, linkBody(customer, supplier)).with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isCreated())
                .andReturn();
        mvc.perform(postJson(LINKS + "/" + idOf(again) + "/cancel", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void onlyTwoActiveFacesOfTheSameCompanyCanBeLinked() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        String customer = activeCustomer(tenant, "KH-L2", "0109990011");
        String otherSupplier = activeSupplier(tenant, "NCC-L2X", "0109990012");
        String noTaxSupplier = activeSupplier(tenant, "NCC-L2N", null);
        String draftSupplier = draftSupplier(tenant, "NCC-L2D", "0109990011");

        mvc.perform(postJson(LINKS, linkBody(customer, otherSupplier)).with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-LINK-TAX-CODE-MISMATCH"));
        mvc.perform(postJson(LINKS, linkBody(customer, noTaxSupplier)).with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-LINK-TAX-CODE-MISMATCH"));
        mvc.perform(postJson(LINKS, linkBody(customer, draftSupplier)).with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-REFERENCE-INACTIVE"));
        mvc.perform(postJson(LINKS, linkBody(customer, UUID.randomUUID().toString()))
                        .with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-REFERENCE-INACTIVE"));
        mvc.perform(postJson(LINKS, "{\"customerId\":\"" + customer + "\",\"supplierId\":\"" + otherSupplier + "\"}")
                        .with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"))
                .andExpect(jsonPath("$.errors[?(@.field=='effectiveFrom')]").exists());
    }

    @Test
    void permissionsAreCheckedAndOtherTenantsNeitherSeeNorTouchLinks() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID other = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        String customer = activeCustomer(tenant, "KH-L3", "0109990021");
        String supplier = activeSupplier(tenant, "NCC-L3", "0109990021");
        String otherCustomer = activeCustomer(other, "KH-L3", "0109990021");
        String otherSupplier = activeSupplier(other, "NCC-L3", "0109990021");

        // Truy vấn gợi ý viết tay cũng chịu RLS: mỗi tenant chỉ thấy cặp của mình dù trùng mã và mã số thuế.
        mvc.perform(get(LINKS + "/suggestions").with(user(tenant, maker, LINK_MAKER)))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].customerId").value(customer))
                .andExpect(jsonPath("$.items[0].supplierId").value(supplier));
        mvc.perform(get(LINKS + "/suggestions").with(user(other, maker, LINK_MAKER)))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].customerId").value(otherCustomer))
                .andExpect(jsonPath("$.items[0].supplierId").value(otherSupplier));

        mvc.perform(postJson(LINKS, linkBody(customer, supplier))
                        .with(user(tenant, maker, "masterdata.customer-supplier-link:read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        String id =
                idOf(mvc.perform(postJson(LINKS, linkBody(customer, supplier)).with(user(tenant, maker, LINK_MAKER)))
                        .andExpect(status().isCreated())
                        .andReturn());
        mvc.perform(postJson(LINKS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, UUID.randomUUID(), LINK_MAKER)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));

        // Tenant khác không đọc, không đổi được liên kết của tenant này, cũng không dùng được khách hàng, nhà cung cấp
        // của nó.
        mvc.perform(get(LINKS + "/" + id).with(user(other, maker, LINK_MAKER)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
        mvc.perform(get(LINKS).with(user(other, maker, LINK_MAKER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(0));
        for (String action : new String[] {"approve", "cancel", "deactivate"}) {
            mvc.perform(postJson(LINKS + "/" + id + "/" + action, "{}")
                            .header("If-Match", "\"0\"")
                            .with(user(
                                    other,
                                    UUID.randomUUID(),
                                    LINK_MAKER[0],
                                    LINK_MAKER[2],
                                    LINK_APPROVER[1],
                                    LINK_APPROVER[2])))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
        }
        mvc.perform(postJson(LINKS, linkBody(customer, supplier)).with(user(other, maker, LINK_MAKER)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-REFERENCE-INACTIVE"));

        mvc.perform(get(LINKS + "/" + id).with(user(tenant, maker, LINK_MAKER)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    /** Lúc duyệt kiểm lại hai bên: khách hàng bị ngừng dùng trong lúc đề nghị còn chờ thì không duyệt được. */
    @Test
    void approvalRechecksThatBothPartiesAreStillActive() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID maker = UUID.randomUUID();
        String customer = activeCustomer(tenant, "KH-L4", "0109990031");
        String supplier = activeSupplier(tenant, "NCC-L4", "0109990031");
        String id =
                idOf(mvc.perform(postJson(LINKS, linkBody(customer, supplier)).with(user(tenant, maker, LINK_MAKER)))
                        .andExpect(status().isCreated())
                        .andReturn());

        mvc.perform(postJson("/api/customers/" + customer + "/deactivate", "{}")
                        .header("If-Match", "\"1\"")
                        .with(user(tenant, UUID.randomUUID(), "masterdata.customer:update")))
                .andExpect(status().isOk());
        mvc.perform(postJson(LINKS + "/" + id + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, UUID.randomUUID(), LINK_APPROVER)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-REFERENCE-INACTIVE"));
        mvc.perform(get(LINKS + "/" + id).with(user(tenant, maker, LINK_MAKER)))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    /**
     * Hai đề nghị cùng lúc cho cùng một khách hàng (với hai nhà cung cấp cùng mã số thuế gốc): khóa advisory xếp hàng chúng,
     * người sau nhận {@code MEP-MD-LINK-EXISTS} chứ không phải lỗi chỉ mục duy nhất.
     */
    @Test
    void concurrentProposalsForTheSameCustomerYieldOneLinkAndOneConflict() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String customer = activeCustomer(tenant, "KH-L5", "0109990041");
        List<String> suppliers = List.of(
                activeSupplier(tenant, "NCC-L5A", "0109990041-001"),
                activeSupplier(tenant, "NCC-L5B", "0109990041-002"));
        AtomicInteger next = new AtomicInteger();

        var outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> mvc.perform(postJson(LINKS, linkBody(customer, suppliers.get(next.getAndIncrement())))
                                .with(user(tenant, UUID.randomUUID(), LINK_MAKER)))
                        .andReturn()
                        .getResponse());

        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getStatus())
                .containsExactlyInAnyOrder(201, 409);
        assertThat(outcomes)
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .filteredOn(response -> response.getStatus() == 409)
                .singleElement()
                .satisfies(response -> assertThat(response.getContentAsString()).contains("MEP-MD-LINK-EXISTS"));
    }

    private String activeCustomer(UUID tenant, String code, String taxCode) throws Exception {
        String id = create(tenant, "/api/customers", code, taxCode);
        approve(tenant, "/api/customers/" + id);
        return id;
    }

    private String activeSupplier(UUID tenant, String code, String taxCode) throws Exception {
        String id = draftSupplier(tenant, code, taxCode);
        approve(tenant, "/api/suppliers/" + id);
        return id;
    }

    private String draftSupplier(UUID tenant, String code, String taxCode) throws Exception {
        return create(tenant, "/api/suppliers", code, taxCode);
    }

    private String create(UUID tenant, String uri, String code, String taxCode) throws Exception {
        String tax = taxCode == null ? "null" : "\"" + taxCode + "\"";
        return idOf(mvc.perform(postJson(
                                uri,
                                "{\"code\":\"" + code + "\",\"name\":\"Công ty " + code + "\",\"taxCode\":" + tax
                                        + ",\"paymentTermDays\":30}")
                        .with(user(tenant, UUID.randomUUID(), PARTNER_MAKER)))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private void approve(UUID tenant, String uri) throws Exception {
        mvc.perform(postJson(uri + "/approve", "{}")
                        .header("If-Match", "\"0\"")
                        .with(user(tenant, UUID.randomUUID(), PARTNER_APPROVER)))
                .andExpect(status().isOk());
    }

    private static String linkBody(String customer, String supplier) {
        return "{\"customerId\":\"" + customer + "\",\"supplierId\":\"" + supplier
                + "\",\"effectiveFrom\":\"2026-01-01\",\"note\":\" Biên bản thỏa thuận số 01 \"}";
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
