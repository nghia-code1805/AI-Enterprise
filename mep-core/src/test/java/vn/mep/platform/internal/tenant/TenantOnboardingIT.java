package vn.mep.platform.internal.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.asTenant;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TestPrincipals;

/**
 * Cổng GĐ 0 "Tạo doanh nghiệp thuê mới, nạp đủ danh mục mẫu": bên vận hành đăng ký tenant kèm quản trị viên đầu tiên, job
 * {@code tenant-provisioning} tạo vai trò mẫu, rồi chính quản trị viên đó (quyền lấy từ bảng {@code plt}, không cấp tay)
 * dựng đơn vị tổ chức, đơn vị tính và nhập kho, mặt hàng, khách hàng, nhà cung cấp từ các tệp ở {@code docs/phases/gd0/data}
 * (ADR 0021, 0028, 0030). Đọc đúng các tệp đó, nên tệp mẫu sai là test đỏ.
 */
@MepWorkerIntegrationTest
class TenantOnboardingIT {

    private static final Path DATA = Path.of("..", "docs", "phases", "gd0", "data");
    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    TenantOperatorService operator;

    @Autowired
    TenantProvisioningJob provisioning;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    void newTenantIsRegisteredProvisionedAndLoadedWithTheSampleCatalogs() throws Exception {
        UUID admin = UUID.randomUUID();
        String code = "onb-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        UUID tenant = asOperator(() -> operator.register(code, "Việt Mộc " + code, null, admin, "Quản trị Việt Mộc"));

        provisioning.run();

        // Quản trị viên đầu tiên chỉ có vai trò Quản trị doanh nghiệp: dựng danh mục tổ chức và đơn vị tính được,
        // nhưng chưa tạo được khách hàng, nhà cung cấp.
        RequestPostProcessor asAdmin = principal(tenant, admin);
        UUID dn01 = createOrgUnit(asAdmin, "DN01", "Công ty TNHH Nội thất Việt Mộc", "LEGAL_ENTITY", null);
        createOrgUnit(asAdmin, "NM01", "Nhà máy 1 Bình Dương", "FACTORY", dn01);
        createOrgUnit(asAdmin, "NM02", "Nhà máy 2 Bình Dương", "FACTORY", dn01);
        createUom(asAdmin, "CAI", "Cái", 0);
        createUom(asAdmin, "M3", "Mét khối", 3);
        createUom(asAdmin, "LIT", "Lít", 2);

        // Muốn nhập khách hàng và nhà cung cấp, người nạp cần thêm vai trò bán hàng và mua hàng (xem data/README.md).
        for (String roleName : new String[] {"Nhân viên bán hàng", "Nhân viên mua hàng"}) {
            mvc.perform(postJson("/api/users/" + admin + "/roles", "{\"roleId\":\"" + roleId(asAdmin, roleName) + "\"}")
                            .with(asAdmin))
                    .andExpect(status().isCreated());
        }
        RequestPostProcessor loader = principal(tenant, admin);

        assertThat(importFile(loader, "WAREHOUSE", "kho.csv")).isEqualTo(5);
        assertThat(importFile(loader, "ITEM", "mat-hang.csv")).isEqualTo(9);
        assertThat(importFile(loader, "CUSTOMER", "khach-hang.csv")).isEqualTo(6);
        assertThat(importFile(loader, "SUPPLIER", "nha-cung-cap.csv")).isEqualTo(5);

        assertThat(total(loader, "/api/org-units")).isEqualTo(3);
        assertThat(total(loader, "/api/uoms")).isEqualTo(3);
        assertThat(total(loader, "/api/warehouses")).isEqualTo(5);
        assertThat(total(loader, "/api/items")).isEqualTo(9);
        assertThat(total(loader, "/api/customers?status=DRAFT")).isEqualTo(6);
        assertThat(total(loader, "/api/suppliers?status=DRAFT")).isEqualTo(5);

        // Người nạp không tự duyệt được khách hàng mình vừa nạp.
        JsonNode firstCustomer = body(mvc.perform(
                                get("/api/customers?status=DRAFT&size=1").with(loader))
                        .andExpect(status().isOk())
                        .andReturn())
                .get("items")
                .get(0);
        String customerId = firstCustomer.get("id").asString();
        String etag = mvc.perform(get("/api/customers/" + customerId).with(loader))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getHeader("ETag");
        mvc.perform(post("/api/customers/" + customerId + "/approve")
                        .header("If-Match", etag)
                        .header("Idempotency-Key", "approve-" + UUID.randomUUID())
                        .with(principal(tenant, admin, "masterdata.customer:approve")))
                .andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- công cụ

    private UUID createOrgUnit(RequestPostProcessor as, String code, String name, String type, UUID parent)
            throws Exception {
        String parentJson = parent == null ? "" : ",\"parentId\":\"" + parent + "\"";
        MvcResult result = mvc.perform(postJson(
                                "/api/org-units",
                                "{\"code\":\"" + code + "\",\"name\":\"" + name + "\",\"unitType\":\"" + type + "\""
                                        + parentJson + "}")
                        .with(as))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(body(result).get("id").asString());
    }

    private void createUom(RequestPostProcessor as, String code, String name, int decimals) throws Exception {
        mvc.perform(postJson(
                                "/api/uoms",
                                "{\"code\":\"" + code + "\",\"name\":\"" + name + "\",\"decimals\":" + decimals + "}")
                        .with(as))
                .andExpect(status().isCreated());
    }

    private String roleId(RequestPostProcessor as, String roleName) throws Exception {
        JsonNode roles = body(mvc.perform(get("/api/roles?size=100").with(as))
                .andExpect(status().isOk())
                .andReturn());
        for (JsonNode role : roles.get("items")) {
            if (roleName.equals(role.get("name").asString())) {
                return role.get("id").asString();
            }
        }
        throw new AssertionError("Không có vai trò mẫu " + roleName);
    }

    /** Nạp một tệp mẫu, đòi 0 dòng lỗi, ghi chính thức và trả số dòng đã nạp. */
    private int importFile(RequestPostProcessor as, String kind, String fileName) throws Exception {
        byte[] content = readSample(fileName);
        MvcResult staged = mvc.perform(post("/api/import-batches")
                        .param("kind", kind)
                        .param("fileName", fileName)
                        .contentType(CSV)
                        .content(content)
                        .with(as))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode batch = body(staged);
        assertThat(batch.get("errorRows").asInt())
                .as("%s: số dòng lỗi", fileName)
                .isZero();
        String etag = staged.getResponse().getHeader("ETag");
        MvcResult committed = mvc.perform(
                        post("/api/import-batches/" + batch.get("id").asString() + "/commit")
                                .header("If-Match", etag)
                                .header("Idempotency-Key", "commit-" + UUID.randomUUID())
                                .with(as))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(body(committed).get("status").asString()).isEqualTo("COMMITTED");
        return batch.get("totalRows").asInt();
    }

    private static byte[] readSample(String fileName) throws IOException {
        Path file = DATA.resolve(fileName);
        assertThat(file).as("tệp mẫu %s", file.toAbsolutePath()).exists();
        return Files.readAllBytes(file);
    }

    private long total(RequestPostProcessor as, String uri) throws Exception {
        String separator = uri.contains("?") ? "&" : "?";
        return body(mvc.perform(get(uri + separator + "size=1").with(as))
                        .andExpect(status().isOk())
                        .andReturn())
                .get("totalItems")
                .asLong();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** Người dùng với đúng các quyền hiện có trong bảng {@code plt} (cộng quyền phụ nếu có), không cấp tay. */
    private RequestPostProcessor principal(UUID tenant, UUID user, String... extra) {
        Set<String> codes = new HashSet<>(asTenant(
                tenant,
                () -> tx.execute(s ->
                        jdbc.sql("""
                                select p.code
                                from plt.user_role ur
                                join plt.role_permission rp on rp.tenant_id = ur.tenant_id and rp.role_id = ur.role_id
                                join plt.permission p on p.id = rp.permission_id
                                where ur.user_id = :user
                                """).param("user", user).query(String.class).list())));
        codes.addAll(Set.of(extra));
        return authentication(TestPrincipals.user(tenant, user, codes));
    }

    private static <T> T asOperator(java.util.function.Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new MepAuthenticationToken(
                new ServiceClient("mep-ops", Set.of("operator.tenant:create", "operator.tenant:update"))));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
