package vn.mep.manufacturing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.manufacturing.internal.bom.Bom;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.manufacturing.internal.bom.BomService;
import vn.mep.manufacturing.internal.planning.ItemPlanning;
import vn.mep.manufacturing.internal.planning.ItemPlanningService;
import vn.mep.manufacturing.internal.planning.ProcurementType;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.org.OrgUnitService;
import vn.mep.masterdata.internal.org.OrgUnitType;
import vn.mep.masterdata.internal.partner.CustomerService;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.Ids;
import vn.mep.purchasing.internal.order.PurchaseOrder;
import vn.mep.purchasing.internal.order.PurchaseOrderService;
import vn.mep.sales.internal.order.SalesOrder;
import vn.mep.sales.internal.order.SalesOrderService;
import vn.mep.sales.internal.pricelist.SalesLinePricing;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Dự báo, kế hoạch sản xuất tổng và MRP (GĐ 3 lát 4, thiết kế GĐ 3 mục 7, ADR 0053) trên PostgreSQL thật, từ API qua outbox tới đề xuất và
 * chứng từ nháp. Ví dụ hai cấp dùng đúng số tính tay của {@code docs/phases/gd3/data/README.md}; phép tính kiểm kỹ hơn ở
 * {@code MrpCalculatorTest}.
 */
@MepWorkerIntegrationTest
class PlanningAndMrpIT {

    private static final LocalDate TODAY = LocalDate.of(2026, 6, 15);

    private static final String[] PLANNER = {
        "manufacturing.plan:read",
        "manufacturing.plan:create",
        "manufacturing.plan:update",
        "manufacturing.order:read",
        "manufacturing.order:create",
        "purchasing.requisition:read",
        "purchasing.requisition:create",
        "purchasing.order:read",
        "purchasing.order:create",
        "purchasing.price:read"
    };
    private static final String[] SETUP = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.org-unit:create",
        "masterdata.warehouse:create",
        "masterdata.supplier:create",
        "masterdata.customer:create",
        "manufacturing.bom:create",
        "manufacturing.bom:update",
        "manufacturing.plan:create"
    };

    @Autowired
    BomService boms;

    @Autowired
    ItemPlanningService plannings;

    @Autowired
    PurchaseOrderService purchaseOrders;

    @Autowired
    SalesOrderService salesOrders;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    OrgUnitService orgUnits;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    SupplierService suppliers;

    @Autowired
    CustomerService customers;

    @Autowired
    OutboxProcessor processor;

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

    private record Plant(
            UUID tenant,
            UUID factory,
            UUID workshop,
            UUID piece,
            UUID chair,
            UUID frame,
            UUID wood,
            UUID screw,
            UUID warehouse,
            UUID supplier,
            UUID customer,
            UUID planner) {

        String name(String itemId) {
            UUID id = UUID.fromString(itemId);
            return id.equals(chair) ? "G" : id.equals(frame) ? "KG" : id.equals(wood) ? "GO" : "VIT";
        }
    }

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-15T03:00:00Z"));
    }

    // ---- MRP từ đầu tới cuối ----

    @Test
    void theHandCalculatedExampleRunsThroughTheOutboxAndConvertsOnce() {
        Plant p = plant();
        purchaseOrder(p, p.wood(), "200", LocalDate.of(2026, 6, 20));
        planLine(p, p.chair(), "2026-06-30", "100");

        Reply requested = call(p, runRequest("2026-07-31"));
        assertThat(requested.status()).as(requested.body().toString()).isEqualTo(202);
        assertThat(requested.text("status")).isEqualTo("REQUESTED");
        assertThat(call(p, runRequest("2026-07-31")).text("code")).isEqualTo("MEP-MFG-MRP-RUNNING");
        drain();

        Reply done = call(p, get("/api/mrp-runs/" + requested.text("id")));
        assertThat(done.text("status")).isEqualTo("DONE");
        assertThat(done.body().path("issues")).isEmpty();
        assertThat(suggestions(p))
                .containsExactlyInAnyOrder(
                        "BUY GO 300.0000 2026-06-11>2026-06-21 trễ 500.0000",
                        "BUY GO 200.0000 2026-06-15>2026-06-25 180.0000",
                        "BUY VIT 756.0000 2026-06-25>2026-06-25 756.0000",
                        "MAKE KG 100.0000 2026-06-21>2026-06-25 90.0000",
                        "MAKE G 90.0000 2026-06-25>2026-06-30 0.0000");

        // Chuyển đổi cả năm đề xuất: một đề nghị mua ba dòng, hai lệnh nháp.
        List<String> ids = suggestionIds(p);
        Reply missing = call(p, convert(ids, null, null));
        assertThat(missing.text("code")).isEqualTo("MEP-MFG-PLAN-INVALID");
        assertThat(fields(missing)).containsExactlyInAnyOrder("purchase", "production");
        Reply converted = call(p, convert(ids, p, p));
        assertThat(converted.status()).as(converted.body().toString()).isEqualTo(200);
        Reply requisition = call(p, get("/api/requisitions/" + converted.text("requisitionId")));
        assertThat(requisition.text("status")).isEqualTo("DRAFT");
        assertThat(requisition.body().path("lines")).hasSize(3);
        assertThat(converted.body().path("productionOrderIds")).hasSize(2);
        List<String> orders = new ArrayList<>();
        converted.body().path("productionOrderIds").forEach(id -> {
            Reply order = call(p, get("/api/production-orders/" + id.asString()));
            orders.add(order.text("status") + " " + p.name(order.text("itemId")) + " " + order.text("quantity") + " "
                    + order.text("startDate") + ">" + order.text("dueDate"));
        });
        assertThat(orders)
                .containsExactlyInAnyOrder(
                        "DRAFT KG 100.0000 2026-06-21>2026-06-25", "DRAFT G 90.0000 2026-06-25>2026-06-30");

        assertThat(call(p, convert(ids, p, p)).text("code")).isEqualTo("MEP-MFG-SUGGESTION-NOT-OPEN");
        assertThat(suggestions(p)).isEmpty();

        // Chứng từ nháp vừa sinh đã là nguồn và nhu cầu, nên chạy lại không đề xuất thêm gì.
        runMrp(p);
        assertThat(suggestions(p)).isEmpty();
        assertThat(count(p, "select count(*) from mfg.mrp_suggestion where status = 'CONVERTED'"))
                .as("đề xuất đã chuyển đổi được giữ")
                .isEqualTo(5);
    }

    @Test
    void aNewRunReplacesOpenSuggestionsAndARepeatedEventDoesNotDuplicateThem() {
        Plant p = plant();
        planLine(p, p.wood(), "2026-06-30", "500");
        String first = runMrp(p);
        List<String> old = suggestionIds(p);
        assertThat(old).hasSize(1);

        // Worker chết sau khi ghi kết quả nhưng trước khi đánh dấu sự kiện: sự kiện được xử lý lại.
        inTenant(
                p,
                () -> jdbc.sql("delete from plt.outbox_handled where handler = 'manufacturing-mrp'")
                        .update());
        assertThat(inTenant(p, () -> jdbc.sql("""
                                update plt.outbox_event set status = 'PENDING', processed_at = null
                                where event_type = 'mfg.MrpRequested'
                                """).update())).isEqualTo(1);
        drain();
        assertThat(suggestionIds(p)).isEqualTo(old);

        String second = runMrp(p);
        assertThat(second).isNotEqualTo(first);
        assertThat(suggestionIds(p)).hasSize(1).doesNotContainAnyElementsOf(old);
        assertThat(call(p, convert(old, p, null)).text("code"))
                .as("đề xuất của lần chạy trước đã bị thay")
                .isEqualTo("MEP-MFG-SUGGESTION-NOT-OPEN");
    }

    @Test
    void aStuckRunIsReplacedAndItsLateEventDoesNothing() {
        Plant p = plant();
        planLine(p, p.wood(), "2026-06-30", "500");
        String stuck = call(p, runRequest("2026-07-31")).text("id");
        clock.advance(Duration.ofMinutes(14));
        assertThat(call(p, runRequest("2026-07-31")).status()).isEqualTo(409);
        clock.advance(Duration.ofMinutes(1));
        String next = call(p, runRequest("2026-07-31")).text("id");
        drain();
        assertThat(call(p, get("/api/mrp-runs/" + stuck)).text("status")).isEqualTo("FAILED");
        assertThat(call(p, get("/api/mrp-runs/" + next)).text("status")).isEqualTo("DONE");
        assertThat(suggestionIds(p)).hasSize(1);
        assertThat(call(p, get("/api/mrp-runs")).body().path("totalItems").asInt())
                .isEqualTo(2);
    }

    @Test
    void aMissingBomIsAnIssueOfTheRunAndTheRangeIsChecked() {
        Plant p = plant();
        UUID table = AsTenantUser.callAsUser(
                p.tenant(),
                UUID.randomUUID(),
                () -> {
                    UUID id = item("BAN", ItemType.FINISHED_GOOD, p.piece());
                    planning(id, ProcurementType.MAKE, 0, "0", null);
                    return id;
                },
                SETUP);
        planLine(p, table, "2026-06-30", "5");
        String run = runMrp(p);
        JsonNode issues = call(p, get("/api/mrp-runs/" + run)).body().path("issues");
        assertThat(issues).hasSize(1);
        assertThat(issues.get(0).path("itemId").asString()).isEqualTo(table.toString());
        assertThat(issues.get(0).path("message").asString()).contains("chưa có BOM hiệu lực");

        assertThat(call(p, runRequest("2026-06-14")).text("code")).isEqualTo("MEP-MFG-PLAN-INVALID");
        assertThat(call(p, runRequest("2029-01-01")).text("code")).isEqualTo("MEP-MFG-PLAN-INVALID");
    }

    @Test
    void twoPeopleConvertingTheSameSuggestionProduceOneDocument() {
        Plant p = plant();
        planLine(p, p.wood(), "2026-06-30", "500");
        runMrp(p);
        List<String> ids = suggestionIds(p);
        Queue<Integer> statuses = new ConcurrentLinkedQueue<>();
        Concurrency.runTogether(
                2,
                Duration.ofSeconds(60),
                () -> statuses.add(call(p, convert(ids, p, null)).status()));
        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(count(p, "select count(*) from pur.requisition")).isEqualTo(1);
    }

    // ---- dự báo, kế hoạch, gợi ý ----

    @Test
    void forecastsAndPlanLinesAreEditedDirectlyWithVersionChecks() {
        Plant p = plant();
        String body = "{\"itemId\":\"" + p.chair() + "\",\"month\":\"2026-07-01\",\"quantity\":\"120\"}";
        Reply created = call(p, postJson("/api/demand-forecasts", body));
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        assertThat(fields(call(p, postJson("/api/demand-forecasts", body)))).containsExactly("month");
        assertThat(fields(call(p, postJson("/api/demand-forecasts", body.replace("07-01", "08-02")))))
                .containsExactly("month");
        assertThat(fields(call(
                        p,
                        postJson(
                                "/api/demand-forecasts",
                                body.replace("07-01", "08-01").replace("\"120\"", "\"0\"")))))
                .containsExactly("quantity");
        String uri = "/api/demand-forecasts/" + created.text("id");
        Reply changed = call(p, putJson(uri, "{\"quantity\":\"130\"}", created.etag()));
        assertThat(changed.text("quantity")).isEqualTo("130.0000");
        assertThat(call(p, putJson(uri, "{\"quantity\":\"1\"}", created.etag())).text("code"))
                .isEqualTo("MEP-API-CONFLICT");
        assertThat(call(p, delete(uri)).status()).isEqualTo(428);
        assertThat(call(p, delete(uri).header("If-Match", Objects.requireNonNull(changed.etag())))
                        .status())
                .isEqualTo(204);
        assertThat(call(p, get(uri)).status()).isEqualTo(404);

        Reply line = planLine(p, p.chair(), "2026-07-10", "40");
        String lineUri = "/api/plan-lines/" + line.text("id");
        Reply moved = call(
                p, putJson(lineUri, "{\"dueDate\":\"2026-07-12\",\"quantity\":\"45\",\"note\":\"Dời\"}", line.etag()));
        assertThat(moved.text("dueDate")).isEqualTo("2026-07-12");
        assertThat(call(p, get("/api/plan-lines?from=2026-07-01&to=2026-07-31"))
                        .body()
                        .path("totalItems")
                        .asInt())
                .isEqualTo(1);
        assertThat(call(p, delete(lineUri).header("If-Match", Objects.requireNonNull(moved.etag())))
                        .status())
                .isEqualTo(204);
    }

    @Test
    void theMonthlySuggestionTakesTheLargerOfForecastAndOpenOrders() {
        Plant p = plant();
        forecast(p, p.chair(), "2026-06-01", "10");
        forecast(p, p.chair(), "2026-07-01", "50");
        salesOrder(p, "30", null);
        salesOrder(p, "5", LocalDate.of(2026, 6, 20));
        salesOrder(p, "20", LocalDate.of(2026, 7, 5));
        planLine(p, p.chair(), "2026-07-10", "15");

        Reply reply = call(p, get("/api/production-plan/suggestions?from=2026-06-15&to=2026-07-01"));
        List<String> rows = new ArrayList<>();
        reply.body()
                .forEach(row -> rows.add(p.name(row.path("itemId").asString()) + " "
                        + row.path("month").asString() + " "
                        + row.path("forecast").asString() + "/"
                        + row.path("openOrders").asString() + "/"
                        + row.path("suggested").asString() + "/"
                        + row.path("planned").asString()));
        assertThat(rows)
                .as("đơn không có ngày giao tính vào tháng hiện tại")
                .containsExactly(
                        "G 2026-06-01 10.0000/35.0000/35.0000/0", "G 2026-07-01 50.0000/20.0000/50.0000/15.0000");
        assertThat(call(p, get("/api/production-plan/suggestions?from=2026-06-01&to=2028-06-30"))
                        .text("code"))
                .isEqualTo("MEP-MFG-PLAN-INVALID");
        assertThat(call(p, get("/api/production-plan/suggestions?from=2026-07-01&to=2026-06-30"))
                        .status())
                .isEqualTo(400);
    }

    @Test
    void aProductionOrderMayReferToAnOpenSalesOrderLineOfTheSameItem() {
        Plant p = plant();
        SalesOrder open = salesOrder(p, "10", null);
        UUID line = open.sortedLines().getFirst().requireId();
        Reply created = call(p, postJson("/api/production-orders", productionOrder(p, p.chair(), line)));
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        assertThat(created.text("salesOrderLineId")).isEqualTo(line.toString());
        assertThat(fields(call(p, postJson("/api/production-orders", productionOrder(p, p.frame(), line)))))
                .containsExactly("salesOrderLineId");
        assertThat(fields(
                        call(p, postJson("/api/production-orders", productionOrder(p, p.chair(), UUID.randomUUID())))))
                .containsExactly("salesOrderLineId");
    }

    // ---- quyền, cách ly, tốc độ ----

    @Test
    void anotherTenantSeesNothingAndMissingPermissionsAreRefused() {
        Plant p = plant();
        Plant other = plant();
        Reply line = planLine(p, p.wood(), "2026-06-30", "500");
        Reply forecast = forecast(p, p.chair(), "2026-07-01", "5");
        String run = runMrp(p);
        List<String> ids = suggestionIds(p);
        assertThat(ids).isNotEmpty();

        assertThat(call(other, get("/api/plan-lines/" + line.text("id"))).status())
                .isEqualTo(404);
        assertThat(call(other, get("/api/demand-forecasts/" + forecast.text("id")))
                        .status())
                .isEqualTo(404);
        assertThat(call(other, get("/api/mrp-runs/" + run)).status()).isEqualTo(404);
        assertThat(suggestionIds(other)).isEmpty();
        assertThat(call(other, convert(ids, other, other)).status()).isEqualTo(409);
        for (String table : List.of("demand_forecast", "plan_line", "mrp_run", "mrp_issue", "mrp_suggestion")) {
            assertThat(count(other, "select count(*) from mfg." + table))
                    .as(table)
                    .isZero();
        }

        assertThat(call(p, runRequest("2026-07-31"), "manufacturing.plan:read").status())
                .isEqualTo(403);
        assertThat(call(p, get("/api/mrp-suggestions"), "manufacturing.order:read")
                        .status())
                .isEqualTo(403);
        assertThat(call(p, convert(ids, p, p), "manufacturing.plan:update").status())
                .as("còn cần quyền lập đề nghị mua")
                .isEqualTo(403);
        assertThat(suggestionIds(p))
                .as("lần chuyển đổi bị từ chối không để lại gì")
                .isEqualTo(ids);
    }

    /** 1.000 mặt hàng ba cấp (100 sản phẩm, 300 bán thành phẩm, 600 vật tư), 1.200 dòng kế hoạch: ngưỡng của ADR 0053 là 30 giây. */
    @Test
    void aThousandItemsFinishWellWithinTheLimit() {
        Plant p = plant();
        inTenant(p, () -> {
            // Id tính từ số thứ tự, vì role ứng dụng không được tạo bảng tạm.
            jdbc.sql("""
                            insert into mfg.bom (id, tenant_id, item_id, version_no, effective_from, output_quantity, status, version,
                                created_at, created_by, updated_at, updated_by)
                            select md5('b' || :s || n)::uuid, :t, md5('i' || :s || n)::uuid, 1, date '2026-01-01', 1, 'ACTIVE', 0,
                                now(), :t, now(), :t
                            from generate_series(1, 400) n
                            """)
                    .param("t", p.tenant())
                    .param("s", p.tenant().toString())
                    .update();
            jdbc.sql("""
                            insert into mfg.bom_line (id, tenant_id, bom_id, line_no, kind, item_id, uom_id, quantity,
                                base_quantity, scrap_percent, version, created_at, created_by, updated_at, updated_by)
                            select gen_random_uuid(), :t, md5('b' || :s || n)::uuid, k, 'MATERIAL',
                                md5('i' || :s || case when n <= 100 then 101 + (n * 7 + k * 29) % 300
                                    else 401 + (n * 11 + k * 59) % 600 end)::uuid,
                                :t, 2, 2, 3, 0, now(), :t, now(), :t
                            from generate_series(1, 400) n cross join generate_series(1, 10) k
                            """)
                    .param("t", p.tenant())
                    .param("s", p.tenant().toString())
                    .update();
            jdbc.sql("""
                            insert into mfg.plan_line (id, tenant_id, item_id, due_date, quantity, version, created_at,
                                created_by, updated_at, updated_by)
                            select gen_random_uuid(), :t, md5('i' || :s || n)::uuid, date '2026-07-01' + w * 7, 10 + n, 0,
                                now(), :t, now(), :t
                            from generate_series(1, 100) n cross join generate_series(0, 11) w
                            """)
                    .param("t", p.tenant())
                    .param("s", p.tenant().toString())
                    .update();
            return true;
        });
        call(p, runRequest("2026-12-31"));
        long started = System.nanoTime();
        drain();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
        long written = count(p, "select count(*) from mfg.mrp_suggestion");
        System.out.println("MRP 1.000 mặt hàng: " + written + " đề xuất trong " + elapsed.toMillis() + " ms");
        assertThat(written).isGreaterThan(5000);
        assertThat(elapsed).isLessThan(Duration.ofSeconds(30));
    }

    // ---- dựng dữ liệu ----

    /** Doanh nghiệp của ví dụ tính tay: BOM hai cấp, thông số hoạch định và tồn đầu; chưa có kế hoạch. */
    private Plant plant() {
        UUID tenant = TenantFixtures.newTenant();
        UUID root = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Plant plant = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    UUID factory = orgUnits.create("NM", "Nhà máy", OrgUnitType.FACTORY, root, null, null, null)
                            .requireId();
                    UUID workshop = orgUnits.create("PX", "Phân xưởng", OrgUnitType.WORKSHOP, factory, null, null, null)
                            .requireId();
                    UUID piece = uoms.create("CAI", "Cái", 0).requireId();
                    UUID chair = item("G", ItemType.FINISHED_GOOD, piece);
                    UUID frame = item("KG", ItemType.SEMI_FINISHED, piece);
                    UUID wood = item("GO", ItemType.RAW_MATERIAL, piece);
                    UUID screw = item("VIT", ItemType.RAW_MATERIAL, piece);
                    bom(frame, "2", bomLine(wood, piece, "10", null));
                    bom(
                            chair,
                            "1",
                            bomLine(frame, piece, "1", null),
                            bomLine(screw, piece, "8", "5"),
                            bomLine(wood, piece, "2", null));
                    planning(chair, ProcurementType.MAKE, 5, "10", null);
                    planning(frame, ProcurementType.MAKE, 4, "0", "50");
                    planning(wood, ProcurementType.BUY, 10, "50", "100");
                    return new Plant(
                            tenant,
                            factory,
                            workshop,
                            piece,
                            chair,
                            frame,
                            wood,
                            screw,
                            warehouses
                                    .create("K", "Kho", WarehouseType.STANDARD, factory, null)
                                    .requireId(),
                            suppliers
                                    .create("NCC", "Nhà cung cấp", null, null, 30, null)
                                    .requireId(),
                            customers.create("KH", "Khách hàng", null, null, 30).requireId(),
                            UUID.randomUUID());
                },
                SETUP);
        AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    suppliers.approve(plant.supplier(), 0);
                    return customers.approve(plant.customer(), 0);
                },
                "masterdata.supplier:approve",
                "masterdata.customer:approve");
        inTenant(
                plant,
                () -> jdbc.sql("update md.customer set credit_limit = 1000000000")
                        .update());
        stock(plant, plant.warehouse(), plant.chair(), "20");
        stock(plant, plant.warehouse(), plant.frame(), "30");
        stock(plant, plant.warehouse(), plant.wood(), "100");
        UUID defective = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> warehouses
                        .create("KL", "Kho hàng lỗi", WarehouseType.DEFECTIVE, plant.factory(), null)
                        .requireId(),
                SETUP);
        stock(plant, defective, plant.wood(), "9999");
        return plant;
    }

    /** Ghi thẳng số tồn: MRP chỉ đọc số lượng, đường phiếu kho có test riêng. */
    private void stock(Plant p, UUID warehouse, UUID item, String quantity) {
        inTenant(
                p,
                () -> jdbc.sql("""
                                insert into inv.stock_balance (id, tenant_id, item_id, warehouse_id, quantity, value,
                                    reserved_quantity, version,
                                    created_at, created_by, updated_at, updated_by)
                                values (:id, :t, :item, :warehouse, :quantity, 0, 0, 0, now(), :t, now(), :t)
                                """)
                        .param("id", Ids.newId())
                        .param("t", p.tenant())
                        .param("item", item)
                        .param("warehouse", warehouse)
                        .param("quantity", new BigDecimal(quantity))
                        .update());
    }

    private UUID item(String code, ItemType type, UUID uom) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, ItemTracking.NONE, false, null)
                .requireId();
    }

    private void planning(UUID item, ProcurementType kind, int leadTime, String safety, @Nullable String lot) {
        plannings.create(
                item,
                new ItemPlanning.Content(
                        kind, leadTime, new BigDecimal(safety), lot == null ? null : new BigDecimal(lot)));
    }

    private void bom(UUID item, String output, BomService.LineInput... lines) {
        Bom draft = boms.create(
                item, new BomService.Content(LocalDate.of(2026, 1, 1), new BigDecimal(output), List.of(lines)));
        boms.activate(draft.requireId(), Objects.requireNonNull(draft.getVersion()));
    }

    private static BomService.LineInput bomLine(UUID item, UUID uom, String quantity, @Nullable String scrap) {
        return new BomService.LineInput(
                BomLineKind.MATERIAL,
                item,
                uom,
                new BigDecimal(quantity),
                scrap == null ? null : new BigDecimal(scrap),
                null);
    }

    /** Đơn mua còn nháp cũng là hàng đang về. */
    private void purchaseOrder(Plant p, UUID item, String quantity, LocalDate expected) {
        PurchaseOrder order = AsTenantUser.callAsUser(
                p.tenant(),
                UUID.randomUUID(),
                () -> purchaseOrders.create(new PurchaseOrderService.OrderContent(
                        p.factory(),
                        TODAY,
                        p.supplier(),
                        p.warehouse(),
                        "Mua gỗ",
                        List.of(new PurchaseOrderService.LineInput(
                                item, p.piece(), new BigDecimal(quantity), BigDecimal.TEN, null, expected)))),
                PLANNER);
        Reply reply = call(p, get("/api/purchase-orders/" + order.requireId()));
        assertThat(reply.body().path("lines").get(0).path("expectedDate").asString())
                .isEqualTo(expected.toString());
    }

    private SalesOrder salesOrder(Plant p, String quantity, @Nullable LocalDate deliveryDate) {
        SalesOrder draft = AsTenantUser.callAsUser(
                p.tenant(),
                UUID.randomUUID(),
                () -> {
                    UUID id = salesOrders
                            .create(new SalesOrderService.OrderContent(
                                    p.factory(),
                                    TODAY,
                                    p.customer(),
                                    p.warehouse(),
                                    deliveryDate,
                                    "Bán ghế",
                                    List.of(new SalesLinePricing.LineInput(
                                            p.chair(),
                                            p.piece(),
                                            new BigDecimal(quantity),
                                            new BigDecimal("100000"),
                                            null))))
                            .requireId();
                    salesOrders.submit(id, null);
                    return salesOrders.get(id);
                },
                "sales.order:read",
                "sales.order:create");
        return AsTenantUser.callAsUser(
                p.tenant(),
                UUID.randomUUID(),
                () -> salesOrders.approve(draft.requireId(), Objects.requireNonNull(draft.getVersion()), null, null),
                "sales.order:read",
                "sales.order:approve");
    }

    private static String productionOrder(Plant p, UUID item, UUID salesOrderLine) {
        return "{\"orgUnitId\":\"" + p.workshop() + "\",\"docDate\":\"2026-06-15\",\"itemId\":\"" + item
                + "\",\"quantity\":\"10\",\"materialWarehouseId\":\"" + p.warehouse() + "\",\"receiptWarehouseId\":\""
                + p.warehouse()
                + "\",\"startDate\":\"2026-06-15\",\"dueDate\":\"2026-06-30\",\"description\":\"Theo đơn\""
                + ",\"salesOrderLineId\":\"" + salesOrderLine + "\"}";
    }

    // ---- API ----

    private Reply planLine(Plant p, UUID item, String date, String quantity) {
        Reply reply = call(
                p,
                postJson(
                        "/api/plan-lines",
                        "{\"itemId\":\"" + item + "\",\"dueDate\":\"" + date + "\",\"quantity\":\"" + quantity
                                + "\"}"));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply;
    }

    private Reply forecast(Plant p, UUID item, String month, String quantity) {
        Reply reply = call(
                p,
                postJson(
                        "/api/demand-forecasts",
                        "{\"itemId\":\"" + item + "\",\"month\":\"" + month + "\",\"quantity\":\"" + quantity + "\"}"));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply;
    }

    private static MockHttpServletRequestBuilder runRequest(String to) {
        return postJson("/api/mrp-runs", "{\"to\":\"" + to + "\"}");
    }

    private String runMrp(Plant p) {
        String id = call(p, runRequest("2026-07-31")).text("id");
        drain();
        assertThat(call(p, get("/api/mrp-runs/" + id)).text("status")).isEqualTo("DONE");
        return id;
    }

    private static MockHttpServletRequestBuilder convert(
            List<String> ids, @Nullable Plant purchase, @Nullable Plant production) {
        String body = "{\"suggestionIds\":[\"" + String.join("\",\"", ids) + "\"],\"docDate\":\"2026-06-15\"";
        if (purchase != null) {
            body += ",\"purchase\":{\"orgUnitId\":\"" + purchase.factory() + "\"}";
        }
        if (production != null) {
            body += ",\"production\":{\"orgUnitId\":\"" + production.workshop() + "\",\"materialWarehouseId\":\""
                    + production.warehouse() + "\",\"receiptWarehouseId\":\"" + production.warehouse() + "\"}";
        }
        return postJson("/api/mrp-suggestions/convert", body + "}");
    }

    private static MockHttpServletRequestBuilder putJson(String uri, String body, @Nullable String etag) {
        return put(uri).contentType("application/json").content(body).header("If-Match", Objects.requireNonNull(etag));
    }

    private JsonNode openSuggestions(Plant p) {
        return call(p, get("/api/mrp-suggestions?size=200")).body().path("items");
    }

    private List<String> suggestionIds(Plant p) {
        List<String> ids = new ArrayList<>();
        openSuggestions(p).forEach(line -> ids.add(line.path("id").asString()));
        return ids;
    }

    /** Mỗi đề xuất còn mở: loại, mặt hàng, số lượng, ngày bắt đầu > ngày cần, trễ, nhu cầu từ cấp trên. */
    private List<String> suggestions(Plant p) {
        List<String> lines = new ArrayList<>();
        openSuggestions(p)
                .forEach(line -> lines.add(line.path("kind").asString() + " "
                        + p.name(line.path("itemId").asString()) + " "
                        + line.path("quantity").asString() + " "
                        + line.path("startDate").asString() + ">"
                        + line.path("needDate").asString() + " "
                        + (line.path("late").asBoolean() ? "trễ " : "")
                        + line.path("dependentDemand").asString()));
        return lines;
    }

    private static Set<String> fields(Reply reply) {
        Set<String> fields = new java.util.HashSet<>();
        reply.body()
                .path("errors")
                .forEach(error -> fields.add(error.path("field").asString()));
        return fields;
    }

    private void drain() {
        while (processor.processBatch() > 0) {
            // xử lý hết sự kiện đang chờ
        }
    }

    private long count(Plant p, String sql) {
        return inTenant(p, () -> jdbc.sql(sql).query(Long.class).single());
    }

    private <T> T inTenant(Plant p, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(p.tenant(), () -> tx.execute(status -> action.get())));
    }

    private Reply call(Plant p, MockHttpServletRequestBuilder request, String... permissions) {
        String[] granted = permissions.length == 0 ? PLANNER : permissions;
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(p.tenant(), p.planner(), granted))))
                    .andReturn()
                    .getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
