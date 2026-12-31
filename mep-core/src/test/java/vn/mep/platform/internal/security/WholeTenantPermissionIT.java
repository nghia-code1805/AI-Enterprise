package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.CoversDocumentScope;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;

/**
 * Quyền trên số liệu của cả doanh nghiệp ({@code plt.permission.whole_tenant}, ADR 0074, TK-287): giao ở một chi nhánh thì không có hiệu
 * lực, giao ở toàn doanh nghiệp thì như cũ. Quyền đi qua đúng bộ nạp của ứng dụng, từ bảng vai trò thật.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@CoversDocumentScope({
    "ALLOCATION_RUN",
    "CLOSING_RUN",
    "COSTING_RUN",
    "DEPRECIATION_RUN",
    "FX_REVALUATION_RUN",
    "INCOME_TAX_RUN",
    "OPENING_BALANCE",
    "PROFIT_TRANSFER",
    "VAT_DEDUCTION_RUN"
})
class WholeTenantPermissionIT {

    private static final String RANGE = "?from=2026-05-01&to=2026-05-31";

    private static final List<String> RUNS = List.of(
            "/api/allocation-runs",
            "/api/closing-runs",
            "/api/costing-runs",
            "/api/depreciation-runs",
            "/api/fx-revaluation-runs",
            "/api/income-tax-runs",
            "/api/profit-transfers",
            "/api/vat-deduction-runs");

    private static final List<String> READS = List.of(
            "/api/cost-allocation-bases",
            "/api/fiscal-periods?year=2026",
            "/api/posting-rules",
            "/api/posting-events",
            "/api/open-items",
            "/api/open-items/by-partner?partnerType=CUSTOMER",
            "/api/open-item-clearings",
            "/api/financial-statements/B01" + RANGE,
            "/api/ledger-books/S03A" + RANGE,
            "/api/inventory-reconciliation?date=2026-05-31",
            "/api/payroll-reconciliation?date=2026-05-31",
            // Cùng mã quyền với phiếu kế toán, nên service tự kiểm chứ không dựa vào cờ của danh mục.
            "/api/journal-entries" + RANGE,
            "/api/journal-entries/of-document?documentType=JOURNAL_VOUCHER&documentId=" + UUID.randomUUID());

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    PermissionResolver permissions;

    private UUID tenant = new UUID(0, 0);
    private UUID company = new UUID(0, 0);
    private UUID branch = new UUID(0, 0);

    @BeforeEach
    void setUp() {
        tenant = TenantFixtures.newTenant();
        company = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        branch = TenantFixtures.newBranch(tenant, company);
    }

    @Test
    void aBranchAccountantSeesNothingComputedOnTheWholeCompany() throws Exception {
        CurrentUser inBranch = accountant(branch);
        CurrentUser everywhere = accountant(null);
        List<String> reads = new ArrayList<>(READS);
        RUNS.forEach(run -> reads.add(run + RANGE + "&year=2026"));

        for (String uri : reads) {
            assertThat(status(get(uri), inBranch)).as("ở chi nhánh: " + uri).isEqualTo(403);
            assertThat(status(get(uri), everywhere))
                    .as("toàn doanh nghiệp: " + uri)
                    .isEqualTo(200);
        }
        for (String uri : RUNS) {
            boolean yearly = uri.contains("income-tax") || uri.contains("profit");
            String body = "{\"orgUnitId\":\"" + branch + "\",\"year\":2026" + (yearly ? "}" : ",\"month\":5}");
            assertThat(status(postJson(uri, body), inBranch))
                    .as("lập ở chi nhánh: " + uri)
                    .isEqualTo(403);
            assertThat(status(postJson(uri, body), everywhere))
                    .as("tới được luật nghiệp vụ: " + uri)
                    .isNotIn(400, 403);
        }
        assertThat(status(get("/api/opening-balances/current"), inBranch)).isEqualTo(403);
        assertThat(status(get("/api/opening-balances/current"), everywhere))
                .as("chưa lập chứng từ nào")
                .isEqualTo(404);
        assertThat(status(postJson("/api/fiscal-years", "{\"year\":2026}"), inBranch))
                .isEqualTo(403);
        String part = "{\"openItemId\":\"" + UUID.randomUUID() + "\",\"amount\":\"1\"}";
        assertThat(status(postJson("/api/open-item-clearings", "{\"items\":[" + part + "," + part + "]}"), inBranch))
                .isEqualTo(403);
    }

    @Test
    void theHighestUnitIsStillAUnitAndUnitPermissionsKeepWorking() throws Exception {
        CurrentUser atTheTop = accountant(company);

        assertThat(status(get("/api/closing-runs" + RANGE), atTheTop)).isEqualTo(403);
        assertThat(status(get("/api/journal-entries" + RANGE), atTheTop)).isEqualTo(403);
        assertThat(status(get("/api/journal-vouchers" + RANGE), atTheTop)).isEqualTo(200);
        assertThat(status(get("/api/fixed-assets"), atTheTop)).isEqualTo(200);
        assertThat(atTheTop.hasPermission("accounting.closing:read")).isFalse();
        assertThat(atTheTop.hasPermission("accounting.journal:create")).isTrue();
    }

    @Test
    void everyActionOfAFeatureHasTheSameReach() {
        List<String> mixed =
                inTenant(() -> jdbc.sql("select module || '.' || feature from plt.permission group by module, feature"
                                + " having count(distinct whole_tenant) > 1")
                        .query(String.class)
                        .list());

        assertThat(mixed).isEmpty();
    }

    /** Người giữ một vai trò có mọi quyền kế toán, giao ở {@code unit}. */
    private CurrentUser accountant(@Nullable UUID unit) {
        UUID user = UUID.randomUUID();
        UUID role = UUID.randomUUID();
        inTenant(() -> {
            insert(
                    "insert into plt.app_user (id, tenant_id, display_name, status, %s) values (:id, :t, 'Kế toán', 'ACTIVE', %s)",
                    user);
            insert("insert into plt.role (id, tenant_id, name, %s) values (:id, :t, '" + role + "', %s)", role);
            insert(
                    "insert into plt.role_permission (id, tenant_id, role_id, permission_id, %s)"
                            + " select gen_random_uuid(), :t, :id, id, %s from plt.permission where module = 'accounting'",
                    role);
            jdbc.sql(audited("insert into plt.user_role (id, tenant_id, user_id, role_id, org_unit_id, %s)"
                            + " values (gen_random_uuid(), :t, :user, :id, :unit, %s)"))
                    .param("t", tenant)
                    .param("user", user)
                    .param("id", role)
                    .param("unit", unit)
                    .update();
            return 1;
        });
        Set<PermissionGrant> grants = TenantContext.callAs(tenant, user, () -> permissions.grantsOf(tenant, user));
        return new CurrentUser(
                user, tenant, "ketoan", "Kế toán", grants.stream().collect(Collectors.toSet()));
    }

    private void insert(String sql, UUID id) {
        jdbc.sql(audited(sql)).param("t", tenant).param("id", id).update();
    }

    private static String audited(String sql) {
        return sql.formatted(
                "version, created_at, created_by, updated_at, updated_by",
                "0, now(), '" + TenantContext.SYSTEM_USER_ID + "', now(), '" + TenantContext.SYSTEM_USER_ID + "'");
    }

    private int status(MockHttpServletRequestBuilder request, CurrentUser user) throws Exception {
        return mvc.perform(request.with(authentication(new MepAuthenticationToken(user))))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private <T> T inTenant(java.util.function.Supplier<T> action) {
        return java.util.Objects.requireNonNull(
                TenantFixtures.asTenant(tenant, () -> tx.execute(status -> action.get())));
    }
}
