package vn.mep.masterdata.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.text.Normalizer;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.partner.Customer;
import vn.mep.masterdata.internal.partner.CustomerService;
import vn.mep.masterdata.internal.uom.Uom;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Tìm theo chữ ({@code q}) và tra tên ({@code /api/labels}) trên PostgreSQL thật (ADR 0072). */
@MepIntegrationTest
@AutoConfigureMockMvc
class TextSearchIT {

    private static final String[] MASTER = {
        "masterdata.uom:read",
        "masterdata.uom:create",
        "masterdata.uom:update",
        "masterdata.item:read",
        "masterdata.item:create",
        "masterdata.customer:read",
        "masterdata.customer:create"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ItemService items;

    @Autowired
    UomService uoms;

    @Autowired
    CustomerService customers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Test
    void searchIgnoresAccentsCaseOrderAndTheWayAccentsAreTyped() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID uom = uom(tenant);
        item(tenant, uom, "BL-08", "Bu lông M8 mạ kẽm");
        item(tenant, uom, "THEP-1", "Thép CUỘN Đặc biệt");
        item(tenant, uom, "GG_50", "Giảm giá 50%");

        for (String q : List.of(
                "bu lông", "BU LONG", "kem bu", "bl-08", "m8", Normalizer.normalize("lông", Normalizer.Form.NFD))) {
            search(tenant, "items", q).andExpect(jsonPath("$.items[*].code", contains("BL-08")));
        }
        search(tenant, "items", "thep dac BIET").andExpect(jsonPath("$.items[*].code", contains("THEP-1")));
        search(tenant, "items", "ĐẶC").andExpect(jsonPath("$.items[*].code", contains("THEP-1")));
        search(tenant, "items", "bu thep").andExpect(jsonPath("$.items", empty()));
        // Mã và tên là hai trường: một từ không khớp vắt qua chỗ nối.
        search(tenant, "items", "08bu").andExpect(jsonPath("$.items", empty()));
        // Ký tự đại diện của LIKE là chữ thường.
        search(tenant, "items", "%").andExpect(jsonPath("$.items[*].code", contains("GG_50")));
        search(tenant, "items", "g_5").andExpect(jsonPath("$.items[*].code", contains("GG_50")));
        search(tenant, "items", "b_l").andExpect(jsonPath("$.items", empty()));
        search(tenant, "items", "\\").andExpect(jsonPath("$.items", empty()));
        search(tenant, "items", " ").andExpect(jsonPath("$.totalItems").value(3));
    }

    @Test
    void aCodeStartingWithTheTypedTextComesFirstUnlessTheUserSortsOtherwise() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID uom = uom(tenant);
        item(tenant, uom, "A-01", "Hộp đựng vít");
        item(tenant, uom, "VIT-02", "Vít gỗ");
        item(tenant, uom, "VIT-01", "Vít sắt");
        search(tenant, "items", "vít").andExpect(jsonPath("$.items[*].code", contains("VIT-01", "VIT-02", "A-01")));
        mvc.perform(get("/api/items")
                        .param("q", "vit")
                        .param("size", "1")
                        .param("page", "1")
                        .with(authentication(TestPrincipals.newUser(tenant, MASTER))))
                .andExpect(jsonPath("$.items[*].code", contains("VIT-02")))
                .andExpect(jsonPath("$.totalItems").value(3));
        mvc.perform(get("/api/items")
                        .param("q", "vit")
                        .param("sort", "name,asc")
                        .with(authentication(TestPrincipals.newUser(tenant, MASTER))))
                .andExpect(jsonPath("$.items[0].code").value("A-01"));
    }

    @Test
    void searchStaysInsideTheTenantAndCombinesWithOtherFilters() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID other = TenantFixtures.newTenant();
        item(tenant, uom(tenant), "A-1", "Sơn đỏ");
        item(other, uom(other), "B-1", "Sơn đỏ");
        search(tenant, "items", "son do").andExpect(jsonPath("$.items[*].code", contains("A-1")));
        mvc.perform(get("/api/items")
                        .param("q", "son")
                        .param("itemType", "FINISHED_GOOD")
                        .with(authentication(TestPrincipals.newUser(tenant, MASTER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", empty()));
        search(tenant, "items", "a b c d e f")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("q"));
    }

    @Test
    void customersAreAlsoFoundByTaxCode() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        customer(tenant, "KH-1", "Công ty Cơ khí An Bình", "0101234567");
        customer(tenant, "KH-2", "Cửa hàng Bình An", null);
        search(tenant, "customers", "0123456").andExpect(jsonPath("$.items[*].code", contains("KH-1")));
        search(tenant, "customers", "binh an").andExpect(jsonPath("$.items[*].code", contains("KH-1", "KH-2")));
        search(tenant, "customers", "cua hang").andExpect(jsonPath("$.items[*].code", contains("KH-2")));
    }

    /** Ai cũng tra được tên, kể cả người không có quyền xem danh mục; id của doanh nghiệp khác bị bỏ qua. */
    @Test
    void labelsAreReadableWithoutCatalogPermissionButOnlyInsideTheTenant() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID other = TenantFixtures.newTenant();
        Uom active = AsTenantUser.call(tenant, () -> uoms.create("CAI", "Cái", 0), MASTER);
        UUID customer = customer(tenant, "KH-9", "Khách nháp", null);
        UUID foreign = AsTenantUser.call(other, () -> uoms.create("KG", "Ki-lô-gam", 3), MASTER)
                .requireId();
        AsTenantUser.run(
                tenant,
                () -> uoms.update(active.requireId(), active.getVersion(), "Cái", 0, MasterStatus.INACTIVE),
                MASTER);

        labels(tenant, "UOM", active.requireId() + "," + foreign)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(active.requireId().toString()))
                .andExpect(jsonPath("$[0].code").value("CAI"))
                .andExpect(jsonPath("$[0].name").value("Cái"))
                .andExpect(jsonPath("$[0].inactive").value(true));
        labels(tenant, "CUSTOMER", customer.toString())
                .andExpect(jsonPath("$[0].name").value("Khách nháp"))
                .andExpect(jsonPath("$[0].inactive").value(false));
        for (String kind : List.of("ORG_UNIT", "WAREHOUSE", "LOCATION", "ITEM", "SUPPLIER", "USER")) {
            labels(tenant, kind, UUID.randomUUID().toString())
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", empty()));
        }
    }

    @Test
    void employeeLabelsNeedThePermissionAndBadRequestsSayWhy() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String id = UUID.randomUUID().toString();
        labels(tenant, "EMPLOYEE", id).andExpect(status().isForbidden());
        labels(tenant, "EMPLOYEE", id, "hr.employee:read").andExpect(status().isOk());
        labels(tenant, "NOPE", id)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("kind"));
        labels(tenant, "UOM", "khong-phai-uuid").andExpect(status().isBadRequest());
        String tooMany =
                Stream.generate(() -> UUID.randomUUID().toString()).limit(101).collect(Collectors.joining(","));
        labels(tenant, "UOM", tooMany)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("ids"));
        mvc.perform(get("/api/labels/UOM").param("ids", id)).andExpect(status().isUnauthorized());
    }

    /** Cột chữ tìm do database sinh: đổi tên là tìm được theo tên mới, và nhật ký thay đổi không nhắc tới cột đó. */
    @Test
    void renamingUpdatesTheSearchTextWithoutPollutingTheAuditLog() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        Uom uom = AsTenantUser.call(tenant, () -> uoms.create("THUNG", "Thùng", 0), MASTER);
        AsTenantUser.run(
                tenant,
                () -> uoms.update(uom.requireId(), uom.getVersion(), "Kiện lớn", 0, MasterStatus.ACTIVE),
                MASTER);
        search(tenant, "uoms", "kien").andExpect(jsonPath("$.items[*].code", containsInAnyOrder("THUNG")));
        List<String> changes = TenantFixtures.asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("select changes::text from plt.audit_log where entity_id = :id")
                        .param("id", uom.requireId())
                        .query(String.class)
                        .list()));
        assertThat(changes).hasSize(2).noneMatch(text -> text.contains("searchText"));
    }

    /** 20.000 mặt hàng: một lần tìm ba từ dưới 200 ms (thiết kế C1 lát 1, mục 8). Lấy lần nhanh nhất để máy bận không làm đỏ. */
    @Test
    void searchingTwentyThousandItemsStaysFast() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID uom = uom(tenant);
        item(tenant, uom, "MAU", "Mặt hàng mẫu");
        TenantFixtures.runAsTenant(
                tenant, () -> tx.executeWithoutResult(status -> jdbc.sql("""
                        insert into md.item (id, tenant_id, code, name, item_type, accounting_group, base_uom_id, tracking,
                                             has_expiry, vat_category, status, version, created_at, created_by, updated_at,
                                             updated_by)
                        select gen_random_uuid(), tenant_id, 'SP-' || n, 'Bu lông thép mạ kẽm cỡ ' || n, item_type,
                               accounting_group, base_uom_id, tracking, has_expiry, vat_category, status, 0, created_at,
                               created_by, updated_at, updated_by
                          from md.item, generate_series(1, 20000) n
                         where code = 'MAU'
                        """).update()));
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 5; i++) {
            long start = System.nanoTime();
            search(tenant, "items", "kem bu 19999").andExpect(jsonPath("$.items[*].code", contains("SP-19999")));
            best = Math.min(best, System.nanoTime() - start);
        }
        assertThat(Duration.ofNanos(best)).isLessThan(Duration.ofMillis(200));
    }

    private ResultActions search(UUID tenant, String list, String q) throws Exception {
        return mvc.perform(
                get("/api/" + list).param("q", q).with(authentication(TestPrincipals.newUser(tenant, MASTER))));
    }

    private ResultActions labels(UUID tenant, String kind, String ids, String... permissions) throws Exception {
        return mvc.perform(get("/api/labels/" + kind)
                .param("ids", ids)
                .with(authentication(TestPrincipals.newUser(tenant, permissions))));
    }

    private UUID uom(UUID tenant) {
        return AsTenantUser.call(tenant, () -> uoms.create("CAI", "Cái", 0), MASTER)
                .requireId();
    }

    private void item(UUID tenant, UUID uom, String code, String name) {
        AsTenantUser.run(
                tenant,
                () -> items.create(code, name, ItemType.MERCHANDISE, null, uom, ItemTracking.NONE, false, null),
                MASTER);
    }

    private UUID customer(UUID tenant, String code, String name, String taxCode) {
        Customer created = AsTenantUser.call(tenant, () -> customers.create(code, name, taxCode, null, 0), MASTER);
        return created.requireId();
    }
}
