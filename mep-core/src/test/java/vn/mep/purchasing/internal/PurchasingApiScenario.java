package vn.mep.purchasing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Doanh nghiệp mẫu và các bước mua hàng qua API thật, dùng chung cho test đảo hóa đơn mua, trả hàng và giảm công nợ (ADR 0068). */
@MepWorkerIntegrationTest
abstract class PurchasingApiScenario {

    static final String INVOICES = "/api/supplier-invoices";
    static final String MOVES = "/api/stock-moves";
    static final String DAY = "2026-06-15";
    static final String REVERSAL_DAY = "2026-06-20";

    static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.warehouse:create",
        "masterdata.supplier:create",
        "accounting.period:create"
    };
    /** Một người lập, một người duyệt: tách nhiệm theo người, không theo quyền, nên cả hai giữ cùng bộ quyền. */
    static final String[] STAFF = {
        "purchasing.order:read",
        "purchasing.order:create",
        "purchasing.order:approve",
        "purchasing.price:read",
        "purchasing.supplier-invoice:read",
        "purchasing.supplier-invoice:create",
        "purchasing.supplier-invoice:approve",
        "purchasing.supplier-credit-note:read",
        "purchasing.supplier-credit-note:create",
        "purchasing.supplier-credit-note:approve",
        "inventory.costing-policy:read",
        "inventory.costing-policy:update",
        "accounting.journal:read",
        "accounting.journal:create",
        "accounting.journal:approve",
        "finance.receipt:read",
        "finance.receipt:create",
        "finance.receipt:approve",
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update",
        "inventory.stock-move:approve",
        "inventory.cost:read",
        "accounting.fixed-asset:read",
        "accounting.fixed-asset:update",
        "accounting.depreciation:read",
        "accounting.depreciation:create",
        "accounting.depreciation:approve",
        "accounting.posting-event:read",
        "accounting.posting-event:post",
        "accounting.inventory-reconciliation:read",
        "reporting.sales:read",
        "finance.cash-account:create",
        "finance.payment:read",
        "finance.payment:create",
        "finance.payment:approve"
    };

    @Autowired
    SupplierService suppliers;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    DocumentIntegrityJob integrityJob;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    record Company(
            UUID tenant,
            UUID org,
            UUID workshop,
            UUID uom,
            UUID raw,
            UUID warehouse,
            UUID supplier,
            UUID maker,
            UUID checker) {}

    record Reply(int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }

        String code() {
            return text("code");
        }
    }

    @BeforeEach
    void june() {
        on("2026-06-30");
    }

    // ---- chứng từ

    static String outcomeOf(@Nullable Reply reply) {
        Objects.requireNonNull(reply, "reply");
        return reply.status() == 201 ? "201" : reply.code();
    }

    static String reversalBody(String day) {
        return "{\"docDate\":\"" + day + "\",\"reason\":\"Nhập nhầm hóa đơn\"}";
    }

    /** Người lập tạo; trả id. */
    String make(Company c, String uri, String body) {
        Reply reply = maker(c, postJson(uri, body));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply.text("id");
    }

    String submitted(Company c, String uri, String body) {
        String id = make(c, uri, body);
        String base = "/api/" + uri.split("/")[2];
        Reply reply = maker(c, postJson(base + "/" + id + "/submit", "{}"));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return id;
    }

    /** Hóa đơn lệch giá cần thêm một cấp, do người thứ ba duyệt. */
    void approve(Company c, String base, String id, String expected) {
        String path = base + "/" + id;
        Reply reply = checker(c, postJson(path + "/approve", "{}").header("If-Match", etag(c, path)));
        if (reply.text("status").equals("PENDING_APPROVAL")) {
            reply = call(
                    TestPrincipals.user(c.tenant(), UUID.randomUUID(), STAFF),
                    postJson(path + "/approve", "{}").header("If-Match", etag(c, path)));
        }
        assertThat(reply.text("status")).as(reply.body().toString()).isEqualTo(expected);
    }

    /** Trình, duyệt rồi hạch toán. */
    void settle(Company c, String base, String id, String expected) {
        Reply reply = maker(c, postJson(base + "/" + id + "/submit", "{}"));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        approve(c, base, id, expected);
        processor.processBatch();
    }

    String post(Company c, String base, String body) {
        String id = make(c, base, body);
        settle(c, base, id, base.equals("/api/depreciation-runs") ? "POSTED" : "APPROVED");
        assertThat(checker(c, get(base + "/" + id)).text("status")).isEqualTo("POSTED");
        return id;
    }

    /** Đặt và nhận đủ một mặt hàng; trả id phiếu nhập. */
    String receive(Company c, String quantity, String price) {
        String orders = "/api/purchase-orders";
        String order = make(
                c,
                orders,
                "{\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY + "\",\"supplierId\":\"" + c.supplier()
                        + "\",\"warehouseId\":\"" + c.warehouse()
                        + "\",\"description\":\"Mua thép\",\"lines\":[{\"itemId\":\"" + c.raw() + "\",\"uomId\":\""
                        + c.uom() + "\",\"quantity\":\"" + quantity + "\",\"unitPrice\":\"" + price + "\"}]}");
        settle(c, orders, order, "APPROVED");
        String receipt = make(
                c,
                MOVES + "/from-source",
                "{\"sourceDocType\":\"PURCHASE_ORDER\",\"sourceDocId\":\"" + order + "\",\"docDate\":\"" + DAY + "\"}");
        settle(c, MOVES, receipt, "POSTED");
        return receipt;
    }

    String receiptLine(Company c) {
        return inTenant(
                c,
                () -> jdbc.sql("select id from pur.receipt_line")
                        .query(UUID.class)
                        .single()
                        .toString());
    }

    static String invoice(Company c, String kind, String number, String lines) {
        return "{\"kind\":\"" + kind + "\",\"orgUnitId\":\"" + c.org() + "\",\"docDate\":\"" + DAY
                + "\",\"supplierId\":\"" + c.supplier() + "\",\"invoiceSeries\":\"C26TAA\",\"invoiceNo\":\"" + number
                + "\",\"invoiceDate\":\"" + DAY + "\",\"description\":\"Hóa đơn mua\"," + lines + "}";
    }

    static String goodsInvoice(Company c, String number, String receiptLine, String quantity, String price) {
        return invoice(
                c,
                "GOODS",
                number,
                "\"lines\":[{\"receiptLineId\":\"" + receiptLine + "\",\"quantity\":\"" + quantity
                        + "\",\"unitPrice\":\"" + price + "\"}]");
    }

    void useCosting(Company c, String method) {
        if (method.equals("FIFO")) {
            assertThat(maker(
                                    c,
                                    put("/api/costing-policy")
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content("{\"method\":\"FIFO\"}")
                                            .header("If-Match", etag(c, "/api/costing-policy")))
                            .status())
                    .isEqualTo(200);
        }
    }

    // ---- gọi API và đọc sổ

    Reply maker(Company c, MockHttpServletRequestBuilder request) {
        return call(TestPrincipals.user(c.tenant(), c.maker(), STAFF), request);
    }

    Reply checker(Company c, MockHttpServletRequestBuilder request) {
        return call(TestPrincipals.user(c.tenant(), c.checker(), STAFF), request);
    }

    String etag(Company c, String path) {
        return Objects.requireNonNull(checker(c, get(path)).etag());
    }

    Reply call(Authentication who, MockHttpServletRequestBuilder request) {
        try {
            MockHttpServletResponse response =
                    mvc.perform(request.with(authentication(who))).andReturn().getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Mỗi mục "số hiệu số dư", Nợ dương, gồm mọi tài khoản có tiền tố đó. */
    void assertBalances(Company c, String... expected) {
        List<String> actual = new ArrayList<>();
        for (String item : expected) {
            String account = item.split(" ")[0];
            actual.add(account + " "
                    + inTenant(
                            c,
                            () -> jdbc.sql("select coalesce(sum(debit - credit), 0) from acc.journal_line"
                                            + " where starts_with(account_code, :a)")
                                    .param("a", account)
                                    .query(BigDecimal.class)
                                    .single()
                                    .toPlainString()));
        }
        assertThat(actual).containsExactly(expected);
    }

    List<String> entry(Company c, String type, String document) {
        return inTenant(
                c,
                () -> jdbc.sql("""
                        select l.account_code || ' ' || (l.debit - l.credit) as line
                        from acc.journal_line l join acc.journal_entry e on e.id = l.journal_entry_id
                        where e.source_doc_type = :type and e.source_doc_id = :id
                        """)
                        .param("type", type)
                        .param("id", UUID.fromString(document))
                        .query(String.class)
                        .list());
    }

    void assertInventoryMatchesLedger(Company c) {
        JsonNode result =
                maker(c, get("/api/inventory-reconciliation?date=2026-06-30")).body();
        assertThat(result.path("matched").asBoolean(false))
                .as(result.toString())
                .isTrue();
        assertThat(result.path("errorEvents").asLong(-1)).isZero();
        assertThat(result.path("waitingEvents").asLong(-1)).isZero();
    }

    void assertNoIntegrityIssue(Company c) {
        integrityJob.run();
        assertThat(count(c, "select count(*) from plt.document_integrity_issue"))
                .as("nội dung băm ổn định qua lần nạp lại")
                .isZero();
    }

    long count(Company c, String sql) {
        return inTenant(c, () -> jdbc.sql(sql).query(Long.class).single());
    }

    <T> T inTenant(Company c, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(c.tenant(), () -> tx.execute(status -> action.get())));
    }

    void on(String day) {
        clock.setInstant(Instant.parse(day + "T03:00:00Z"));
    }

    Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID org = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID workshop = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Company company = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    periods.openYear(2026);
                    UUID uom = uoms.create("CAI", "Cái", 0).requireId();
                    UUID raw = items.create(
                                    "THEP", "Thép", ItemType.RAW_MATERIAL, null, uom, ItemTracking.NONE, false, null)
                            .requireId();
                    UUID warehouse = warehouses
                            .create("K1", "Kho chính", WarehouseType.STANDARD, org, null)
                            .requireId();
                    UUID supplier = suppliers
                            .create("NCC", "Nhà cung cấp", null, null, 30, null)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    return new Company(
                            tenant, org, workshop, uom, raw, warehouse, supplier, UUID.randomUUID(), UUID.randomUUID());
                },
                MASTER);
        AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> suppliers.approve(company.supplier(), 0),
                "masterdata.supplier:approve");
        return company;
    }
}
