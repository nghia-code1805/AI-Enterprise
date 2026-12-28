package vn.mep.quality.internal;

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
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.inventory.MoveType;
import vn.mep.manufacturing.internal.bom.Bom;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.manufacturing.internal.bom.BomService;
import vn.mep.manufacturing.internal.order.ProductionOrder;
import vn.mep.manufacturing.internal.order.ProductionOrderService;
import vn.mep.manufacturing.internal.planning.PlannedCostService;
import vn.mep.manufacturing.internal.routing.Routing;
import vn.mep.manufacturing.internal.routing.RoutingService;
import vn.mep.manufacturing.internal.workcenter.WorkCenterService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.item.UomConversionService;
import vn.mep.masterdata.internal.org.OrgUnitService;
import vn.mep.masterdata.internal.org.OrgUnitType;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.purchasing.internal.order.PurchaseOrder;
import vn.mep.purchasing.internal.order.PurchaseOrderService;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Chất lượng (GĐ 3 lát 5, ADR 0055, thiết kế GĐ 3 mục 8) qua REST trên PostgreSQL thật: mặt hàng có tiêu chuẩn thì phiếu nhập mua, nhập sản
 * phẩm phải có kết luận khớp số mới trình và duyệt được, hàng không đạt không vào tồn, mặt hàng không có tiêu chuẩn như cũ; kiểm tra trong
 * quá trình chỉ ghi nhận; NCR không vượt số không đạt và người lập không tự duyệt.
 */
@MepWorkerIntegrationTest
class QualityIT {

    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);

    private static final String[] INSPECTOR = {
        "quality.inspection-plan:read",
        "quality.inspection-plan:create",
        "quality.inspection-plan:update",
        "quality.inspection:read",
        "quality.inspection:create",
        "quality.inspection:update",
        "quality.ncr:read",
        "quality.ncr:create"
    };
    private static final String[] SUPERVISOR = {"quality.ncr:read", "quality.ncr:approve"};
    private static final String[] KEEPER = {
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update",
        "inventory.stock-move:approve"
    };
    private static final String[] MAKER = {
        "purchasing.order:read",
        "purchasing.order:create",
        "purchasing.order:approve",
        "manufacturing.order:read",
        "manufacturing.order:create",
        "manufacturing.order:approve"
    };
    private static final String[] SETUP = {
        "masterdata.uom:create",
        "masterdata.uom-conversion:create",
        "masterdata.item:create",
        "masterdata.org-unit:create",
        "masterdata.warehouse:create",
        "masterdata.supplier:create",
        "accounting.period:create",
        "manufacturing.work-center:create",
        "manufacturing.bom:create",
        "manufacturing.bom:update",
        "manufacturing.routing:create",
        "manufacturing.routing:update",
        "manufacturing.planned-cost:create"
    };

    @Autowired
    PurchaseOrderService purchaseOrders;

    @Autowired
    ProductionOrderService productionOrders;

    @Autowired
    BomService boms;

    @Autowired
    RoutingService routings;

    @Autowired
    WorkCenterService workCenters;

    @Autowired
    PlannedCostService plannedCosts;

    @Autowired
    SupplierService suppliers;

    @Autowired
    UomService uoms;

    @Autowired
    UomConversionService conversions;

    @Autowired
    ItemService items;

    @Autowired
    OrgUnitService orgUnits;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    FiscalPeriodService periods;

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

    /** {@code wood} mua theo thùng 12 cái; {@code frame} làm ra không quy trình; {@code chair} có quy trình một công đoạn. */
    private record Plant(
            UUID tenant,
            UUID workshop,
            UUID piece,
            UUID box,
            UUID wood,
            UUID screw,
            UUID frame,
            UUID chair,
            UUID warehouse,
            UUID supplier,
            UUID maker,
            UUID inspector,
            UUID supervisor,
            UUID keeper,
            UUID approver) {}

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }

        /** Trường của các lỗi, cách nhau bằng dấu phẩy. */
        String fields() {
            StringBuilder fields = new StringBuilder();
            body.path("errors")
                    .forEach(error -> fields.append(fields.isEmpty() ? "" : ",")
                            .append(error.path("field").asString("")));
            return fields.toString();
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-15T03:00:00Z"));
    }

    // ---- đầu vào ----

    @Test
    void aPurchaseReceiptOfAnInspectedItemNeedsAConclusionThatMatchesItsNumbers() {
        Plant p = plant();
        PurchaseOrder order = purchaseOrder(p);
        activePlan(p, p.wood(), "IQC", "20");
        Reply receipt = purchaseReceipt(p, order, "10", null);
        String line = lineOf(receipt, p.wood());

        Reply uninspected = submit(p, receipt);
        assertThat(uninspected.text("code")).isEqualTo("MEP-QMS-INSPECTION-REQUIRED");
        assertThat(uninspected.fields())
                .as("ốc vít không có tiêu chuẩn thì không bị hỏi")
                .isEqualTo("lines[0]");

        Reply draft = inspectReceipt(p, line);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        assertThat(draft.text("stage")).isEqualTo("IQC");
        assertThat(draft.text("uomId"))
                .as("đơn vị của dòng phiếu nhập")
                .isEqualTo(p.box().toString());
        assertThat(inspectReceipt(p, line).text("code"))
                .as("mỗi dòng một phiếu đang làm dở")
                .isEqualTo("MEP-QMS-INSPECTION-INVALID");

        Reply empty = conclude(p, draft);
        assertThat(empty.fields()).isEqualTo("acceptedQuantity,acceptedQuantity,sampledQuantity,results[0],results[1]");
        // 119 trên 120 cái đạt: 9,9167 thùng đạt và 0,0833 thùng không đạt.
        Reply small = record(p, draft, "19", "9.9167", "0.0833", null, "10.5", true);
        assertThat(small.body().path("results").path(0).path("passed").asBoolean(true))
                .as("độ ẩm 10,5 vượt ngưỡng trên 10")
                .isFalse();
        assertThat(conclude(p, small).fields()).as("cỡ mẫu 20").isEqualTo("sampledQuantity");
        Reply wrongTotal = record(p, small, "20", "9", "0.0833", null, "10.5", true);
        assertThat(conclude(p, wrongTotal).fields()).isEqualTo("acceptedQuantity");
        Reply concluded = conclude(p, record(p, wrongTotal, "20", "9.9167", "0.0833", null, "10.5", true));
        assertThat(concluded.text("status")).as(concluded.body().toString()).isEqualTo("CONCLUDED");
        assertThat(concluded.text("concludedBy")).isEqualTo(p.inspector().toString());
        assertThat(conclude(p, concluded).text("code")).isEqualTo("MEP-QMS-INSPECTION-CONCLUDED");

        assertThat(submit(p, receipt).text("code"))
                .as("dòng còn ghi 10 đạt, 0 không đạt")
                .isEqualTo("MEP-QMS-INSPECTION-REQUIRED");
        Reply corrected = changeReceipt(p, order, receipt, "9.9167", "0.0833");
        Reply submitted = submit(p, corrected);
        assertThat(submitted.text("status")).as(submitted.body().toString()).isEqualTo("PENDING_APPROVAL");
        Reply posted = approveMove(p, submitted);
        assertThat(posted.text("status")).as(posted.body().toString()).isEqualTo("POSTED");
        assertThat(stock(p, p.wood()))
                .as("0,0833 thùng không đạt không vào tồn")
                .isEqualByComparingTo("119.0004");
        assertThat(inspectReceipt(p, line).text("code"))
                .as("phiếu nhập đã ghi sổ")
                .isEqualTo("MEP-QMS-INSPECTION-INVALID");
    }

    @Test
    void aPlanActivatedWhileAReceiptWaitsBlocksItsApprovalAndTheLastConclusionCounts() {
        Plant p = plant();
        PurchaseOrder order = purchaseOrder(p);
        Reply submitted = submit(p, purchaseReceipt(p, order, "10", null));
        assertThat(submitted.text("status")).as("chưa có tiêu chuẩn: như cũ").isEqualTo("PENDING_APPROVAL");

        activePlan(p, p.wood(), "IQC", "20");
        assertThat(approveMove(p, submitted).text("code")).isEqualTo("MEP-QMS-INSPECTION-REQUIRED");
        String line = lineOf(submitted, p.wood());
        Reply unexplained = record(p, inspectReceipt(p, line), "20", "10", "0", null, "11", true);
        assertThat(conclude(p, unexplained).fields())
                .as("chỉ tiêu không đạt mà nhận cả lô")
                .isEqualTo("note");
        assertThat(conclude(p, record(p, unexplained, "20", "10", "0", "Khách chấp nhận", "11", true))
                        .text("status"))
                .isEqualTo("CONCLUDED");

        clock.advance(Duration.ofMinutes(1));
        assertThat(conclude(p, record(p, inspectReceipt(p, line), "20", "9", "1", null, "9", true))
                        .text("status"))
                .isEqualTo("CONCLUDED");
        assertThat(approveMove(p, submitted).text("code"))
                .as("lần kiểm sau: 9 đạt, 1 không đạt")
                .isEqualTo("MEP-QMS-INSPECTION-REQUIRED");
        clock.advance(Duration.ofMinutes(1));
        conclude(p, record(p, inspectReceipt(p, line), "20", "10", "0", null, "9", true));
        assertThat(approveMove(p, submitted).text("status")).isEqualTo("POSTED");
        assertThat(stock(p, p.wood())).isEqualByComparingTo("120");
    }

    // ---- tiêu chuẩn ----

    @Test
    void activatingANewPlanRetiresThePreviousOneAndLocksItsContent() {
        Plant p = plant();
        Reply first = activePlan(p, p.wood(), "IQC", "20");
        String uri = "/api/inspection-plans/" + first.text("id");
        assertThat(call(p, p.inspector(), putJson(uri, first, planBody(null, null, "5")), INSPECTOR)
                        .text("code"))
                .isEqualTo("MEP-QMS-PLAN-INVALID-STATE");
        Reply second = activePlan(p, p.wood(), "IQC", "5");
        assertThat(second.body().path("versionNo").asInt()).isEqualTo(2);
        assertThat(call(p, p.inspector(), get(uri), INSPECTOR).text("status")).isEqualTo("INACTIVE");
        Reply active = call(
                p, p.inspector(), get("/api/inspection-plans?stage=IQC&status=ACTIVE&itemId=" + p.wood()), INSPECTOR);
        assertThat(active.body().path("items").size())
                .as(active.body().toString())
                .isEqualTo(1);

        Reply invalid = call(
                p,
                p.inspector(),
                postJson(
                        "/api/inspection-plans",
                        "{\"itemId\":\"" + p.wood() + "\",\"stage\":\"FQC\",\"sampleSize\":\"0\",\"criteria\":["
                                + "{\"name\":\"Dài\",\"kind\":\"MEASURE\"},"
                                + "{\"name\":\"Rộng\",\"kind\":\"MEASURE\",\"lowerLimit\":\"2\",\"upperLimit\":\"1\"},"
                                + "{\"name\":\"Màu\",\"kind\":\"PASS_FAIL\",\"lowerLimit\":\"1\"}]}"),
                INSPECTOR);
        assertThat(invalid.text("code")).isEqualTo("MEP-QMS-PLAN-INVALID");
        assertThat(invalid.fields())
                .isEqualTo("sampleSize,criteria[0].lowerLimit,criteria[1].upperLimit,criteria[2].lowerLimit");
    }

    // ---- thành phẩm và trong quá trình ----

    @Test
    void aProductReceiptIsInspectedAndItsRejectsCountAgainstTheOrder() {
        Plant p = plant();
        activePlan(p, p.frame(), "FQC", "3");
        ProductionOrder order = productionOrder(p, p.frame(), "10");
        Reply receipt = productReceipt(p, order, "10");
        assertThat(submit(p, receipt).text("code")).isEqualTo("MEP-QMS-INSPECTION-REQUIRED");
        Reply inspection = inspectReceipt(p, lineOf(receipt, p.frame()));
        assertThat(inspection.status()).as(inspection.body().toString()).isEqualTo(201);
        assertThat(inspection.text("stage")).isEqualTo("FQC");
        conclude(p, record(p, inspection, "3", "8", "2", null, "9", false));
        String body = "{\"docDate\":\"2026-06-15\",\"lines\":[{\"sourceLineId\":\"" + order.requireId()
                + "\",\"quantity\":\"8\",\"rejectedQuantity\":\"2\"}]}";
        Reply corrected = call(p, p.keeper(), putJson("/api/stock-moves/" + receipt.text("id"), receipt, body), KEEPER);
        Reply posted = approveMove(p, submit(p, corrected));
        assertThat(posted.text("status")).as(posted.body().toString()).isEqualTo("POSTED");
        assertThat(stock(p, p.frame())).isEqualByComparingTo("8");
        ProductionOrderService.Progress progress =
                as(p, p.maker(), () -> productionOrders.progress(order.requireId()), MAKER);
        assertThat(progress.received()).isEqualByComparingTo("8");
        assertThat(progress.rejected()).isEqualByComparingTo("2");
    }

    @Test
    void anInProcessInspectionIsRecordedForAnOpenOperationAndBlocksNothing() {
        Plant p = plant();
        activePlan(p, p.chair(), "IPQC", "3");
        ProductionOrder order = productionOrder(p, p.chair(), "10");
        UUID operation = order.sortedOperations().getFirst().requireId();
        Reply draft = call(
                p,
                p.inspector(),
                postJson(
                        "/api/inspections/from-operation",
                        "{\"operationId\":\"" + operation + "\",\"inspectedOn\":\"2026-06-15\"}"),
                INSPECTOR);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        assertThat(draft.text("stage")).isEqualTo("IPQC");
        assertThat(draft.text("productionOrderId")).isEqualTo(order.requireId().toString());
        assertThat(conclude(p, record(p, draft, "3", "4", "1", null, "9", false))
                        .text("status"))
                .isEqualTo("CONCLUDED");

        inTenant(p, () -> jdbc.sql("""
                        update mfg.production_order_operation set good_quantity = 10 where production_order_id = :order
                        """).param("order", order.requireId()).update());
        assertThat(submit(p, productReceipt(p, order, "10")).text("status"))
                .as("ghế không có tiêu chuẩn thành phẩm")
                .isEqualTo("PENDING_APPROVAL");
        Reply unknown = call(
                p,
                p.inspector(),
                postJson(
                        "/api/inspections/from-operation",
                        "{\"operationId\":\"" + UUID.randomUUID() + "\",\"inspectedOn\":\"2026-06-15\"}"),
                INSPECTOR);
        assertThat(unknown.text("code")).isEqualTo("MEP-QMS-INSPECTION-INVALID");
    }

    // ---- NCR ----

    @Test
    void ncrsNeverExceedTheRejectsAndTheirDecisionBelongsToAnotherPerson() {
        Plant p = plant();
        String inspection = concludedInspection(p);
        assertThat(ncr(p, inspection, "4", "RETURN_TO_SUPPLIER", "Gỗ ẩm").text("code"))
                .isEqualTo("MEP-QMS-NCR-INVALID");
        Reply draft = ncr(p, inspection, "2", "RETURN_TO_SUPPLIER", null);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        assertThat(draft.text("itemId"))
                .as("theo phiếu kiểm tra")
                .isEqualTo(p.wood().toString());
        String uri = "/api/ncrs/" + draft.text("id");
        assertThat(call(p, p.inspector(), postJson(uri + "/submit", "{}"), INSPECTOR)
                        .fields())
                .isEqualTo("cause");
        Reply changed = call(
                p,
                p.inspector(),
                putJson(uri, draft, ncrBody(p, inspection, "3", "RETURN_TO_SUPPLIER", "Gỗ ẩm")),
                INSPECTOR);
        assertThat(changed.status())
                .as("chính phiếu này không tính vào phần đã dùng")
                .isEqualTo(200);
        assertThat(ncr(p, inspection, "0.5", "SCRAP", "Gỗ ẩm").fields()).isEqualTo("quantity");

        Reply submitted = call(p, p.inspector(), postJson(uri + "/submit", "{}"), INSPECTOR);
        assertThat(submitted.text("status")).isEqualTo("PENDING_APPROVAL");
        assertThat(call(p, p.inspector(), withIfMatch(postJson(uri + "/approve", "{}"), submitted), SUPERVISOR)
                        .text("code"))
                .isEqualTo("MEP-PLT-SELF-APPROVAL");
        Reply decided = call(p, p.supervisor(), withIfMatch(postJson(uri + "/approve", "{}"), submitted), SUPERVISOR);
        assertThat(decided.text("status")).as(decided.body().toString()).isEqualTo("APPROVED");
        assertThat(decided.text("docNo")).isEqualTo("NCR-2026-000001");
        assertThat(call(p, p.inspector(), withIfMatch(delete(uri), decided), INSPECTOR)
                        .text("code"))
                .isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");
    }

    @Test
    void twoNcrsWrittenTogetherShareTheRejectsOnlyOnce() {
        Plant p = plant();
        String inspection = concludedInspection(p);
        List<Concurrency.Outcome<Reply>> outcomes =
                Concurrency.runTogether(2, Duration.ofSeconds(30), () -> ncr(p, inspection, "2", "SCRAP", "Gỗ ẩm"));
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).status())
                .as("3 không đạt, hai phiếu mỗi phiếu 2")
                .containsExactlyInAnyOrder(201, 422);
    }

    // ---- quyền và cách ly ----

    @Test
    void anotherTenantSeesNothingAndMissingPermissionsAreRefused() {
        Plant p = plant();
        String inspection = concludedInspection(p);
        assertThat(ncr(p, inspection, "1", "SCRAP", "Gỗ ẩm").status()).isEqualTo(201);
        for (String table :
                List.of("inspection_plan", "inspection_plan_criterion", "inspection", "inspection_result", "ncr")) {
            String sql = "select count(*) from qms." + table + " where tenant_id = '" + p.tenant() + "'";
            assertThat(AsTenantUser.count(MepPostgres.APP, p.tenant(), sql))
                    .as(table)
                    .isPositive();
            assertThat(AsTenantUser.count(MepPostgres.APP, TenantFixtures.TENANT_B, sql))
                    .as(table)
                    .isZero();
        }
        assertThat(
                        AsTenantUser.sqlState(
                                MepPostgres.APP,
                                TenantFixtures.TENANT_B,
                                "insert into qms.inspection_plan (id, tenant_id, item_id,"
                                        + " stage, version_no, sample_size, status, version, created_at, created_by, updated_at, updated_by)"
                                        + " values (gen_random_uuid(), '" + p.tenant()
                                        + "', gen_random_uuid(), 'IQC', 1, 1, 'DRAFT', 0, now(), gen_random_uuid(), now(), gen_random_uuid())"))
                .isEqualTo("42501");
        assertThat(call(p, p.inspector(), get("/api/inspections/" + inspection), "quality.ncr:read")
                        .status())
                .isEqualTo(403);
        assertThat(call(p, p.inspector(), get("/api/inspections?status=CONCLUDED"), INSPECTOR)
                        .body()
                        .path("items")
                        .size())
                .isEqualTo(1);
    }

    // ---- dựng dữ liệu ----

    private Plant plant() {
        UUID tenant = TenantFixtures.newTenant();
        UUID root = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Plant plant = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    periods.openYear(2026);
                    UUID factory = orgUnits.create("NM", "Nhà máy", OrgUnitType.FACTORY, root, null, null, null)
                            .requireId();
                    UUID workshop = orgUnits.create("PX", "Phân xưởng", OrgUnitType.WORKSHOP, factory, null, null, null)
                            .requireId();
                    UUID piece = uoms.create("CAI", "Cái", 0).requireId();
                    UUID box = uoms.create("THUNG", "Thùng", 0).requireId();
                    UUID wood = item("GO", ItemType.RAW_MATERIAL, piece);
                    UUID screw = item("VIT", ItemType.RAW_MATERIAL, piece);
                    UUID frame = item("KG", ItemType.SEMI_FINISHED, piece);
                    UUID chair = item("G", ItemType.FINISHED_GOOD, piece);
                    conversions.create(wood, box, new BigDecimal("12"));
                    UUID warehouse = warehouses
                            .create("K", "Kho", WarehouseType.STANDARD, factory, null)
                            .requireId();
                    bom(frame, wood, piece);
                    bom(chair, wood, piece);
                    UUID center = workCenters.create("MAY", "Máy", workshop).requireId();
                    Routing routing = routings.create(
                            chair,
                            new RoutingService.Content(
                                    LocalDate.of(2026, 1, 1),
                                    List.of(new RoutingService.OperationInput(
                                            "Lắp", center, null, null, new BigDecimal("10000")))));
                    routings.activate(routing.requireId(), Objects.requireNonNull(routing.getVersion()));
                    plannedCosts.create(frame, LocalDate.of(2026, 1, 1), new BigDecimal("240000"));
                    plannedCosts.create(chair, LocalDate.of(2026, 1, 1), new BigDecimal("300000"));
                    UUID supplier = suppliers
                            .create("NCC", "Nhà cung cấp", null, null, 30, null)
                            .requireId();
                    return new Plant(
                            tenant,
                            workshop,
                            piece,
                            box,
                            wood,
                            screw,
                            frame,
                            chair,
                            warehouse,
                            supplier,
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID(),
                            UUID.randomUUID());
                },
                SETUP);
        as(plant, UUID.randomUUID(), () -> suppliers.approve(plant.supplier(), 0), "masterdata.supplier:approve");
        return plant;
    }

    private UUID item(String code, ItemType type, UUID uom) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, ItemTracking.NONE, false, null)
                .requireId();
    }

    private void bom(UUID item, UUID material, UUID uom) {
        Bom draft = boms.create(
                item,
                new BomService.Content(
                        LocalDate.of(2026, 1, 1),
                        BigDecimal.ONE,
                        List.of(new BomService.LineInput(
                                BomLineKind.MATERIAL, material, uom, BigDecimal.ONE, null, null))));
        boms.activate(draft.requireId(), Objects.requireNonNull(draft.getVersion()));
    }

    /** Đơn mua đã duyệt: 10 thùng gỗ và 100 ốc vít. */
    private PurchaseOrder purchaseOrder(Plant p) {
        UUID id = as(
                p,
                p.maker(),
                () -> {
                    UUID draft = purchaseOrders
                            .create(new PurchaseOrderService.OrderContent(
                                    p.workshop(),
                                    DAY,
                                    p.supplier(),
                                    p.warehouse(),
                                    "Mua gỗ",
                                    List.of(
                                            new PurchaseOrderService.LineInput(
                                                    p.wood(),
                                                    p.box(),
                                                    BigDecimal.TEN,
                                                    new BigDecimal("240000"),
                                                    null,
                                                    null),
                                            new PurchaseOrderService.LineInput(
                                                    p.screw(),
                                                    p.piece(),
                                                    new BigDecimal("100"),
                                                    new BigDecimal("500"),
                                                    null,
                                                    null))))
                            .requireId();
                    purchaseOrders.submit(draft, null);
                    return draft;
                },
                MAKER);
        return as(
                p,
                p.approver(),
                () -> {
                    long version = Objects.requireNonNull(purchaseOrders.get(id).getVersion());
                    purchaseOrders.approve(id, version, null, null);
                    return purchaseOrders.get(id);
                },
                MAKER);
    }

    private ProductionOrder productionOrder(Plant p, UUID item, String quantity) {
        ProductionOrder submitted = as(
                p,
                p.maker(),
                () -> productionOrders.submit(
                        productionOrders
                                .create(new ProductionOrderService.OrderContent(
                                        p.workshop(),
                                        DAY,
                                        item,
                                        new BigDecimal(quantity),
                                        p.warehouse(),
                                        p.warehouse(),
                                        DAY,
                                        LocalDate.of(2026, 6, 30),
                                        "Lệnh thử",
                                        null,
                                        null))
                                .requireId(),
                        null),
                MAKER);
        return as(
                        p,
                        p.approver(),
                        () -> productionOrders.approve(
                                submitted.requireId(), Objects.requireNonNull(submitted.getVersion()), null, null),
                        MAKER)
                .order();
    }

    // ---- phiếu nhập ----

    private static String receiptLines(PurchaseOrder order, String quantity, @Nullable String rejected) {
        return "\"lines\":[{\"sourceLineId\":\""
                + order.sortedLines().getFirst().requireId() + "\",\"quantity\":\""
                + quantity + "\"" + (rejected == null ? "" : ",\"rejectedQuantity\":\"" + rejected + "\"")
                + "},{\"sourceLineId\":\"" + order.sortedLines().getLast().requireId()
                + "\",\"quantity\":\"100\"}]";
    }

    private Reply purchaseReceipt(Plant p, PurchaseOrder order, String quantity, @Nullable String rejected) {
        return createReceipt(
                p,
                "{\"sourceDocType\":\"PURCHASE_ORDER\",\"sourceDocId\":\"" + order.requireId()
                        + "\",\"docDate\":\"2026-06-15\"," + receiptLines(order, quantity, rejected) + "}");
    }

    private Reply changeReceipt(Plant p, PurchaseOrder order, Reply receipt, String quantity, String rejected) {
        Reply changed = call(
                p,
                p.keeper(),
                putJson(
                        "/api/stock-moves/" + receipt.text("id"),
                        receipt,
                        "{\"docDate\":\"2026-06-15\"," + receiptLines(order, quantity, rejected) + "}"),
                KEEPER);
        assertThat(changed.status()).as(changed.body().toString()).isEqualTo(200);
        return changed;
    }

    private Reply productReceipt(Plant p, ProductionOrder order, String quantity) {
        return createReceipt(
                p,
                "{\"sourceDocType\":\"PRODUCTION_ORDER\",\"sourceDocId\":\"" + order.requireId()
                        + "\",\"moveType\":\"" + MoveType.PRODUCTION_RECEIPT
                        + "\",\"docDate\":\"2026-06-15\",\"lines\":["
                        + "{\"sourceLineId\":\"" + order.requireId() + "\",\"quantity\":\"" + quantity + "\"}]}");
    }

    private Reply createReceipt(Plant p, String body) {
        Reply created = call(p, p.keeper(), postJson("/api/stock-moves/from-source", body), KEEPER);
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        return created;
    }

    private static String lineOf(Reply receipt, UUID item) {
        for (JsonNode line : receipt.body().path("lines")) {
            if (line.path("itemId").asString("").equals(item.toString())) {
                return line.path("id").asString("");
            }
        }
        throw new AssertionError("Không có dòng của " + item + ": " + receipt.body());
    }

    private Reply submit(Plant p, Reply receipt) {
        return call(p, p.keeper(), postJson("/api/stock-moves/" + receipt.text("id") + "/submit", "{}"), KEEPER);
    }

    private Reply approveMove(Plant p, Reply receipt) {
        return call(
                p,
                p.approver(),
                withIfMatch(postJson("/api/stock-moves/" + receipt.text("id") + "/approve", "{}"), receipt),
                KEEPER);
    }

    // ---- chất lượng ----

    /** Tiêu chuẩn đang dùng có hai chỉ tiêu: độ ẩm từ 8 đến 10, và bề mặt đạt/không đạt. */
    private Reply activePlan(Plant p, UUID item, String stage, String sampleSize) {
        Reply draft =
                call(p, p.inspector(), postJson("/api/inspection-plans", planBody(item, stage, sampleSize)), INSPECTOR);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        Reply active = call(
                p,
                p.inspector(),
                withIfMatch(postJson("/api/inspection-plans/" + draft.text("id") + "/activate", "{}"), draft),
                INSPECTOR);
        assertThat(active.text("status")).as(active.body().toString()).isEqualTo("ACTIVE");
        return active;
    }

    private static String planBody(@Nullable UUID item, @Nullable String stage, String sampleSize) {
        return "{" + (item == null ? "" : "\"itemId\":\"" + item + "\",\"stage\":\"" + stage + "\",")
                + "\"sampleSize\":\"" + sampleSize + "\",\"criteria\":["
                + "{\"name\":\"Độ ẩm\",\"kind\":\"MEASURE\",\"lowerLimit\":\"8\",\"upperLimit\":\"10\"},"
                + "{\"name\":\"Bề mặt\",\"kind\":\"PASS_FAIL\"}]}";
    }

    private Reply inspectReceipt(Plant p, String line) {
        return call(
                p,
                p.inspector(),
                postJson(
                        "/api/inspections/from-receipt-line",
                        "{\"stockMoveLineId\":\"" + line + "\",\"inspectedOn\":\"2026-06-15\"}"),
                INSPECTOR);
    }

    private Reply record(
            Plant p,
            Reply inspection,
            String sampled,
            String accepted,
            String rejected,
            @Nullable String note,
            String moisture,
            boolean surface) {
        Reply recorded = call(
                p,
                p.inspector(),
                putJson(
                        "/api/inspections/" + inspection.text("id"),
                        inspection,
                        "{\"inspectedOn\":\"2026-06-15\",\"sampledQuantity\":\"" + sampled
                                + "\",\"acceptedQuantity\":\""
                                + accepted + "\",\"rejectedQuantity\":\"" + rejected + "\","
                                + (note == null ? "" : "\"note\":\"" + note + "\",")
                                + "\"results\":[{\"lineNo\":1,\"measuredValue\":\"" + moisture
                                + "\"},{\"lineNo\":2,\"passed\":" + surface + "}]}"),
                INSPECTOR);
        assertThat(recorded.status()).as(recorded.body().toString()).isEqualTo(200);
        return recorded;
    }

    private Reply conclude(Plant p, Reply inspection) {
        return call(
                p,
                p.inspector(),
                withIfMatch(postJson("/api/inspections/" + inspection.text("id") + "/conclude", "{}"), inspection),
                INSPECTOR);
    }

    /** Phiếu kiểm tra đầu vào đã kết luận: 7 thùng đạt, 3 thùng không đạt. */
    private String concludedInspection(Plant p) {
        activePlan(p, p.wood(), "IQC", "20");
        Reply receipt = purchaseReceipt(p, purchaseOrder(p), "10", null);
        Reply concluded =
                conclude(p, record(p, inspectReceipt(p, lineOf(receipt, p.wood())), "20", "7", "3", null, "11", false));
        assertThat(concluded.text("status")).as(concluded.body().toString()).isEqualTo("CONCLUDED");
        return concluded.text("id");
    }

    private static String ncrBody(
            Plant p, String inspection, String quantity, String disposition, @Nullable String cause) {
        return "{\"orgUnitId\":\"" + p.workshop() + "\",\"docDate\":\"2026-06-15\",\"inspectionId\":\"" + inspection
                + "\",\"quantity\":\"" + quantity + "\",\"defect\":\"Ẩm quá mức\","
                + (cause == null ? "" : "\"cause\":\"" + cause + "\",") + "\"disposition\":\"" + disposition + "\"}";
    }

    private Reply ncr(Plant p, String inspection, String quantity, String disposition, @Nullable String cause) {
        return call(
                p,
                p.inspector(),
                postJson("/api/ncrs", ncrBody(p, inspection, quantity, disposition, cause)),
                INSPECTOR);
    }

    // ---- chung ----

    private BigDecimal stock(Plant p, UUID item) {
        return inTenant(
                p,
                () -> jdbc.sql("select coalesce(sum(quantity), 0) from inv.stock_balance where item_id = :item")
                        .param("item", item)
                        .query(BigDecimal.class)
                        .single());
    }

    private static <T> T as(Plant p, UUID user, Supplier<T> action, String... permissions) {
        return AsTenantUser.callAsUser(p.tenant(), user, action, permissions);
    }

    private <T> T inTenant(Plant p, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(p.tenant(), () -> tx.execute(status -> action.get())));
    }

    private static MockHttpServletRequestBuilder putJson(String uri, Reply seen, String body) {
        return withIfMatch(put(uri).contentType(MediaType.APPLICATION_JSON).content(body), seen);
    }

    private static MockHttpServletRequestBuilder withIfMatch(MockHttpServletRequestBuilder request, Reply seen) {
        return request.header("If-Match", Objects.requireNonNull(seen.etag()));
    }

    private Reply call(Plant p, UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(p.tenant(), user, permissions))))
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
