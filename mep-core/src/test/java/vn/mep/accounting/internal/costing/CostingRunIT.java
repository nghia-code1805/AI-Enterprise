package vn.mep.accounting.internal.costing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.inventory.InventoryApi;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.manufacturing.internal.bom.Bom;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.manufacturing.internal.bom.BomService;
import vn.mep.manufacturing.internal.order.ProductionOrder;
import vn.mep.manufacturing.internal.order.ProductionOrderMaterial;
import vn.mep.manufacturing.internal.order.ProductionOrderService;
import vn.mep.manufacturing.internal.planning.PlannedCostService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.org.OrgUnitService;
import vn.mep.masterdata.internal.org.OrgUnitType;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Chứng từ giá thành (GĐ 3 lát 3a, ADR 0052) trên PostgreSQL thật, số liệu theo ví dụ hai cấp ở thiết kế GĐ 3 mục 9.9: lệnh K làm 100
 * khung (250.000 một khung, giá tạm 240.000), lệnh B dùng 80 khung làm 60 ghế, còn dở dang 20 ghế (450.000 một ghế, giá tạm 440.000).
 */
@MepWorkerIntegrationTest
class CostingRunIT {

    private static final String RUNS = "/api/costing-runs";
    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);
    private static final LocalDate MONTH_END = LocalDate.of(2026, 6, 30);

    private static final String[] PLANNER = {
        "manufacturing.order:read",
        "manufacturing.order:create",
        "manufacturing.order:cancel",
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update"
    };
    private static final String[] APPROVER = {
        "manufacturing.order:read",
        "manufacturing.order:approve",
        "inventory.stock-move:read",
        "inventory.stock-move:approve"
    };
    private static final String[] ACCOUNTANT = {"accounting.costing:read", "accounting.costing:create"};
    private static final String[] CHIEF = {"accounting.costing:read", "accounting.costing:approve"};
    private static final String[] SETUP = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.org-unit:create",
        "masterdata.warehouse:create",
        "accounting.period:create",
        "manufacturing.bom:create",
        "manufacturing.bom:update",
        "manufacturing.planned-cost:create"
    };

    @Autowired
    ProductionOrderService orders;

    @Autowired
    StockMoveService moves;

    @Autowired
    InventoryApi inventory;

    @Autowired
    BomService boms;

    @Autowired
    PlannedCostService plannedCosts;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    OrgUnitService orgUnits;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    GeneralLedger ledger;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private record Plant(
            UUID tenant,
            UUID factory,
            UUID workshop,
            UUID piece,
            UUID wood,
            UUID screw,
            UUID frame,
            UUID chair,
            UUID warehouse,
            UUID store,
            UUID maker,
            UUID checker) {}

    /** Tháng 6 của ví dụ; phiếu kho đã ghi sổ, sự kiện chưa hạch toán. */
    private record Example(Plant p, ProductionOrder k, ProductionOrder b) {}

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }

        String messages() {
            return body.path("detail").asString("") + body.path("errors");
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-15T03:00:00Z"));
    }

    @Test
    void theTwoLevelExampleIsCostedAllocatedAndSubmitted() {
        Example e = example();
        Plant p = e.p();
        String body = body(p, 6, exclusion(p.workshop(), "6278", "800000"), "");
        assertThat(costing(p, postJson(RUNS, body)).messages()).contains("chưa kết thúc");
        clock.setInstant(Instant.parse("2026-07-03T03:00:00Z"));
        assertThat(costing(p, postJson(RUNS, body)).messages())
                .as("bảy phiếu kho của hai lệnh chưa hạch toán")
                .contains("đang chờ");
        drain();
        Reply noHours = costing(p, postJson(RUNS, body));
        assertThat(noHours.text("code")).isEqualTo("MEP-ACC-COSTING-INVALID");
        assertThat(noHours.messages()).as("chưa báo giờ công nào").contains("627", "LABOR_HOURS");

        Reply basis = costing(
                p,
                postJson(
                        "/api/cost-allocation-bases",
                        "{\"orgUnitId\":\"" + p.factory()
                                + "\",\"element\":\"OVERHEAD\",\"basis\":\"MATERIAL_COST\"}"));
        assertThat(basis.status()).as(basis.body().toString()).isEqualTo(201);

        Reply created = costing(p, postJson(RUNS, body));
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        assertThat(created.text("docDate")).isEqualTo("2026-06-30");
        assertThat(created.text("totalCost")).isEqualTo("52000000");
        assertThat(created.text("totalExcluded")).isEqualTo("800000");
        assertThat(created.text("totalVariance")).isEqualTo("1600000");
        String uri = RUNS + "/" + created.text("id");

        JsonNode sheets = costing(p, get(uri)).body().path("sheets");
        assertThat(sheets.size()).isEqualTo(2);
        assertSheet(sheets.path(0), e.k(), "0", "25000000", "250000.0000", "1000000", "0");
        assertSheet(sheets.path(1), e.b(), "1", "27000000", "450000.0000", "600000", "6700000");
        assertThat(sheets.path(1).path("varianceIn").asString("")).isEqualTo("800000");
        assertThat(costing(p, get(uri + "/allocations")).body())
                .as("4.600.000 của nhà máy chia theo 621 là 20 : 26 triệu")
                .extracting(part -> part.path("productionOrderId").asString("") + " "
                        + part.path("amount").asString(""))
                .containsExactly(e.k().requireId() + " 2000000", e.b().requireId() + " 2600000");
        assertThat(costing(p, get(uri + "/variances")).body())
                .extracting(part -> part.path("target").asString("") + " "
                        + part.path("quantity").asString("") + " "
                        + part.path("amount").asString(""))
                .containsExactlyInAnyOrder("STOCK 20.0000 200000", "ORDER 80.0000 800000", "STOCK 60.0000 600000");

        assertThat(costing(p, postJson(RUNS, body)).messages()).contains("còn hiệu lực");
        assertThat(call(p, p.maker(), get(uri), PLANNER).status())
                .as("giá thành là số nhạy cảm")
                .isEqualTo(403);
        Plant other = plant();
        assertThat(costing(other, get(uri)).status()).as("doanh nghiệp khác").isEqualTo(404);

        Reply submitted = costing(p, postJson(uri + "/submit", "{}"));
        assertThat(submitted.text("status")).as(submitted.body().toString()).isEqualTo("PENDING_APPROVAL");
        Reply returned = call(
                p,
                p.checker(),
                postJson(uri + "/return", "{\"comment\":\"Kiểm lại dở dang\"}")
                        .header("If-Match", Objects.requireNonNull(submitted.etag())),
                CHIEF);
        assertThat(returned.text("status")).isEqualTo("DRAFT");

        cost(p, "6271", "100000", e.b(), MONTH_END);
        assertThat(costing(p, postJson(uri + "/submit", "{}")).text("code")).isEqualTo("MEP-ACC-COSTING-STALE");
        Reply again = costing(
                p, postJson(uri + "/recalculate", "{}").header("If-Match", Objects.requireNonNull(returned.etag())));
        assertThat(again.text("totalCost")).isEqualTo("52100000");
        assertThat(costing(p, postJson(uri + "/submit", "{}")).text("status")).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void theEnteredPartIsCheckedReplacedAndDeletedWithTheDraft() {
        Example e = example();
        Plant p = e.p();
        drain();
        clock.setInstant(Instant.parse("2026-07-03T03:00:00Z"));
        String shared = exclusion(p.factory(), "6277", "4600000") + "," + exclusion(p.workshop(), "6278", "800000");

        String twoOwners = "{\"productionOrderId\":\"" + e.k().requireId() + "\",\"orgUnitId\":\"" + p.workshop()
                + "\",\"accountCode\":\"6278\",\"amount\":\"1\",\"reason\":\"Đủ mười ký tự\"}";
        Reply malformed =
                costing(p, postJson(RUNS, body(p, 6, twoOwners + "," + exclusion(p.workshop(), "154", "1"), "")));
        assertThat(malformed.text("code")).isEqualTo("MEP-API-VALIDATION");
        assertThat(malformed.body().path("errors"))
                .extracting(error -> error.path("field").asString(""))
                .containsExactlyInAnyOrder("exclusions[0]", "exclusions[1].accountCode");
        assertThat(costing(p, postJson(RUNS, body(p, 6, shared, override(e.k(), "1"))))
                        .messages())
                .as("lệnh đã đóng không còn dở dang")
                .contains("đã đóng");

        Reply created = costing(p, postJson(RUNS, body(p, 6, shared, override(e.b(), "15"))));
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        String uri = RUNS + "/" + created.text("id");
        assertThat(costing(p, get(uri))
                        .body()
                        .path("sheets")
                        .path(1)
                        .path("closingMaterial")
                        .asString(""))
                .as("26.800.000 × 15 / 75, khung còn nguyên chênh lệch −1.000.000 khi không chịu chi phí chung")
                .isEqualTo("5040000");

        String update =
                "{\"wipMethod\":\"EQUIVALENT_UNITS\",\"description\":\"Theo sản lượng tương đương\",\"exclusions\":["
                        + shared + "]}";
        Reply updated = costing(
                p,
                put(uri).contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .header("If-Match", Objects.requireNonNull(created.etag())));
        assertThat(updated.text("wipMethod")).as(updated.body().toString()).isEqualTo("EQUIVALENT_UNITS");
        JsonNode detail = costing(p, get(uri)).body();
        assertThat(detail.path("wipOverrides").size()).isZero();
        assertThat(detail.path("exclusions").size()).isEqualTo(2);
        assertThat(detail.path("sheets").path(1).path("closingLabor").asString(""))
                .as("4.000.000 × 20 / 80")
                .isEqualTo("1000000");
        assertThat(costing(p, delete(uri).header("If-Match", Objects.requireNonNull(created.etag())))
                        .status())
                .as("phiên bản cũ")
                .isEqualTo(409);
        assertThat(costing(p, delete(uri).header("If-Match", Objects.requireNonNull(updated.etag())))
                        .status())
                .isEqualTo(204);
        assertThat(costing(p, get(uri)).status()).isEqualTo(404);
    }

    @Test
    void monthsAreCostedInOrder() {
        Example e = example();
        Plant p = e.p();
        drain();
        clock.setInstant(Instant.parse("2026-08-03T03:00:00Z"));
        assertThat(costing(p, postJson(RUNS, body(p, 7, "", ""))).messages()).contains("6/2026 chưa chốt");

        Plant empty = plant();
        assertThat(costing(empty, postJson(RUNS, body(empty, 7, "", ""))).messages())
                .as("không có gì để tính")
                .contains("không có chi phí");
    }

    @Test
    void movesBetweenWarehousesAndLaterReversalsDoNotChangeWhatTheMonthUsed() {
        Example e = example();
        Plant p = e.p();
        StockMoveService.LineInput ten = new StockMoveService.LineInput(
                null, p.frame(), p.piece(), dec("10"), null, null, null, null, null, null);
        StockMove draft = as(
                p,
                p.maker(),
                () -> moves.create(new StockMoveService.ManualInput(
                        MoveType.TRANSFER, DAY, p.warehouse(), p.store(), "Chuyển khung", List.of(ten))),
                PLANNER);
        approveMove(p, as(p, p.maker(), () -> moves.submit(draft.requireId(), null), PLANNER));
        postMove(p, e.b(), MoveType.MATERIAL_RETURN, line(e.b(), p.frame(), "5"));

        InventoryApi.ProductionFlow june = flow(p, YearMonth.of(2026, 6));
        assertThat(june.closing())
                .extracting(stock -> stock.warehouseId() + " "
                        + stock.quantity().stripTrailingZeros().toPlainString())
                .containsExactlyInAnyOrder(p.warehouse() + " 15", p.store() + " 10");
        assertThat(june.issued()).singleElement().satisfies(to -> {
            assertThat(to.productionOrderId()).isEqualTo(e.b().requireId());
            assertThat(to.quantity()).isEqualByComparingTo("75");
        });
        assertThat(flow(p, YearMonth.of(2026, 5)).closing()).isEmpty();
        assertThat(flow(p, YearMonth.of(2026, 7)).issued()).isEmpty();
    }

    @Test
    void anAllocationBasisIsUniquePerUnitAndElement() {
        Plant p = plant();
        String uri = "/api/cost-allocation-bases";
        String body = "{\"orgUnitId\":\"" + p.workshop() + "\",\"element\":\"LABOR\",\"basis\":\"PIECEWORK\"}";
        Reply created = costing(p, postJson(uri, body));
        assertThat(created.status()).isEqualTo(201);
        assertThat(costing(p, postJson(uri, body)).text("code")).isEqualTo("MEP-API-CONFLICT");
        assertThat(costing(p, postJson(uri, body.replace("LABOR\"", "MATERIAL\"")))
                        .text("code"))
                .isEqualTo("MEP-API-VALIDATION");
        String one = uri + "/" + created.text("id");
        Reply updated = costing(
                p,
                put(one).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"basis\":\"MACHINE_HOURS\"}")
                        .header("If-Match", Objects.requireNonNull(created.etag())));
        assertThat(updated.text("basis")).isEqualTo("MACHINE_HOURS");
        Plant other = plant();
        assertThat(costing(other, get(uri)).body().size())
                .as("doanh nghiệp khác")
                .isZero();
        assertThat(costing(p, delete(one).header("If-Match", Objects.requireNonNull(updated.etag())))
                        .status())
                .isEqualTo(204);
        assertThat(costing(p, get(uri)).body().size()).isZero();
    }

    // ---- dữ liệu ----

    private Example example() {
        Plant p = plant();
        openingStock(p, p.wood(), "1000", "20000000");
        openingStock(p, p.screw(), "80", "6800000");
        ProductionOrder k = openOrder(p, p.frame(), "100");
        postMove(p, k, MoveType.PRODUCTION_ISSUE, line(k, p.wood(), "1000"));
        postMove(p, k, MoveType.PRODUCTION_RECEIPT, product(k, "100"));
        as(
                p,
                p.maker(),
                () -> orders.close(
                        k.requireId(),
                        Objects.requireNonNull(orders.get(k.requireId()).getVersion()),
                        DAY,
                        null),
                PLANNER);
        ProductionOrder b = openOrder(p, p.chair(), "80");
        postMove(p, b, MoveType.PRODUCTION_ISSUE, line(b, p.frame(), "80"), line(b, p.screw(), "80"));
        postMove(p, b, MoveType.PRODUCTION_RECEIPT, product(b, "60"));
        cost(p, "622", "3000000", k, MONTH_END);
        cost(p, "622", "4000000", b, MONTH_END);
        cost(p, "6271", "300000", b, MONTH_END);
        costOfUnit(p, "6277", "4600000", p.factory());
        costOfUnit(p, "6278", "800000", p.workshop());
        return new Example(p, k, b);
    }

    private Plant plant() {
        UUID tenant = TenantFixtures.newTenant();
        UUID root = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        return AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    periods.openYear(2026);
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    UUID factory = orgUnits.create("NM", "Nhà máy", OrgUnitType.FACTORY, root, null)
                            .requireId();
                    UUID workshop = orgUnits.create("PX", "Phân xưởng", OrgUnitType.WORKSHOP, factory, null)
                            .requireId();
                    UUID piece = uoms.create("CAI", "Cái", 0).requireId();
                    UUID wood = item("GO", ItemType.RAW_MATERIAL, piece);
                    UUID screw = item("OC", ItemType.RAW_MATERIAL, piece);
                    UUID frame = item("KG", ItemType.SEMI_FINISHED, piece);
                    UUID chair = item("G", ItemType.FINISHED_GOOD, piece);
                    bom(frame, material(wood, piece, "10"));
                    bom(chair, material(frame, piece, "1"), material(screw, piece, "1"));
                    plannedCosts.create(frame, LocalDate.of(2026, 1, 1), dec("240000"));
                    plannedCosts.create(chair, LocalDate.of(2026, 1, 1), dec("440000"));
                    return new Plant(
                            tenant,
                            factory,
                            workshop,
                            piece,
                            wood,
                            screw,
                            frame,
                            chair,
                            warehouses
                                    .create("K1", "Kho xưởng", WarehouseType.STANDARD, factory, null)
                                    .requireId(),
                            warehouses
                                    .create("K2", "Kho thành phẩm", WarehouseType.STANDARD, factory, null)
                                    .requireId(),
                            UUID.randomUUID(),
                            UUID.randomUUID());
                },
                SETUP);
    }

    private static BomService.LineInput material(UUID item, UUID uom, String quantity) {
        return new BomService.LineInput(BomLineKind.MATERIAL, item, uom, dec(quantity), null, null);
    }

    private UUID item(String code, ItemType type, UUID uom) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, ItemTracking.NONE, false, null)
                .requireId();
    }

    private void bom(UUID item, BomService.LineInput... lines) {
        Bom draft = boms.create(item, new BomService.Content(LocalDate.of(2026, 1, 1), BigDecimal.ONE, List.of(lines)));
        boms.activate(draft.requireId(), Objects.requireNonNull(draft.getVersion()));
    }

    /** Tồn đầu kèm bút toán Nợ 152 / Có 41111, để đối chiếu tồn – sổ cái khớp từ đầu. */
    private void openingStock(Plant p, UUID item, String quantity, String amount) {
        StockMoveService.LineInput line = new StockMoveService.LineInput(
                null,
                item,
                p.piece(),
                new BigDecimal(quantity),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                new BigDecimal(amount));
        StockMove draft = as(
                p,
                p.maker(),
                () -> moves.create(new StockMoveService.ManualInput(
                        MoveType.OPENING, DAY, p.warehouse(), null, null, List.of(line))),
                PLANNER);
        approveMove(p, as(p, p.maker(), () -> moves.submit(draft.requireId(), null), PLANNER));
        BigDecimal value = new BigDecimal(amount);
        inTenant(
                p,
                () -> ledger.post(new LedgerPosting(
                        p.factory(),
                        DAY,
                        LedgerSource.MANUAL,
                        "TEST_OPENING",
                        UUID.randomUUID(),
                        null,
                        null,
                        null,
                        "Tồn đầu",
                        List.of(
                                new LedgerLine("152", value, BigDecimal.ZERO, null, null, null, null),
                                new LedgerLine("41111", BigDecimal.ZERO, value, null, null, null, null)))));
    }

    private ProductionOrder openOrder(Plant p, UUID item, String quantity) {
        ProductionOrder submitted = as(
                p,
                p.maker(),
                () -> orders.submit(
                        orders.create(new ProductionOrderService.OrderContent(
                                        p.workshop(),
                                        DAY,
                                        item,
                                        dec(quantity),
                                        p.warehouse(),
                                        p.warehouse(),
                                        DAY,
                                        MONTH_END,
                                        "Lệnh thử",
                                        null))
                                .requireId(),
                        null),
                PLANNER);
        return as(
                        p,
                        p.checker(),
                        () -> orders.approve(
                                submitted.requireId(), Objects.requireNonNull(submitted.getVersion()), null, null),
                        APPROVER)
                .order();
    }

    private static StockMoveService.LineInput product(ProductionOrder order, String quantity) {
        return new StockMoveService.LineInput(
                order.requireId(), null, null, dec(quantity), null, null, null, null, null, null);
    }

    private static StockMoveService.LineInput line(ProductionOrder order, UUID item, String quantity) {
        UUID source = order.sortedMaterials().stream()
                .filter(material -> material.getItemId().equals(item))
                .map(ProductionOrderMaterial::requireId)
                .findFirst()
                .orElseThrow();
        return new StockMoveService.LineInput(
                source, null, null, new BigDecimal(quantity), null, null, null, null, null, null);
    }

    private StockMove submitMove(Plant p, ProductionOrder order, MoveType type, StockMoveService.LineInput... lines) {
        return as(
                p,
                p.maker(),
                () -> {
                    StockMove draft = moves.createFromSource(new StockMoveService.SourceInput(
                            ProductionOrder.DOCUMENT_TYPE, order.requireId(), type, DAY, null, List.of(lines)));
                    return moves.submit(draft.requireId(), null);
                },
                PLANNER);
    }

    private StockMove approveOnce(StockMove move) {
        return moves.approve(move.requireId(), Objects.requireNonNull(move.getVersion()), null, null);
    }

    private StockMove approveMove(Plant p, StockMove move) {
        StockMove posted = as(p, p.checker(), () -> approveOnce(move), APPROVER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    private StockMove postMove(Plant p, ProductionOrder order, MoveType type, StockMoveService.LineInput... lines) {
        return approveMove(p, submitMove(p, order, type, lines));
    }

    private StockMove reversal(Plant p, StockMove original) {
        return as(
                p,
                p.maker(),
                () -> moves.submit(
                        moves.reverse(original.requireId(), DAY, "Lập nhầm").requireId(), null),
                PLANNER);
    }

    /** Chi phí ghi đích danh một lệnh. */
    private void cost(Plant p, String account, String amount, ProductionOrder order, LocalDate date) {
        LedgerLine debit = new LedgerLine(
                account, dec(amount), BigDecimal.ZERO, null, null, null, p.workshop(), null, null, order.requireId());
        post(p, date, debit, dec(amount));
    }

    private void costOfUnit(Plant p, String account, String amount, UUID unit) {
        post(p, MONTH_END, new LedgerLine(account, dec(amount), BigDecimal.ZERO, null, null, null, unit), dec(amount));
    }

    private void post(Plant p, LocalDate date, LedgerLine debit, BigDecimal amount) {
        inTenant(
                p,
                () -> ledger.post(new LedgerPosting(
                        p.factory(),
                        date,
                        LedgerSource.MANUAL,
                        "TEST_COST",
                        UUID.randomUUID(),
                        null,
                        null,
                        null,
                        "Chi phí tháng",
                        List.of(debit, new LedgerLine("41111", BigDecimal.ZERO, amount, null, null, null, null)))));
    }

    // ---- yêu cầu ----

    private static String body(Plant p, int month, String exclusions, String overrides) {
        return "{\"orgUnitId\":\"" + p.factory() + "\",\"year\":2026,\"month\":" + month + ",\"exclusions\":["
                + exclusions + "],\"wipOverrides\":[" + overrides + "]}";
    }

    private static String exclusion(UUID unit, String account, String amount) {
        return "{\"orgUnitId\":\"" + unit + "\",\"accountCode\":\"" + account + "\",\"amount\":\"" + amount
                + "\",\"reason\":\"Máy dừng vì mất điện\"}";
    }

    private static String override(ProductionOrder order, String quantity) {
        return "{\"productionOrderId\":\"" + order.requireId() + "\",\"wipQuantity\":\"" + quantity
                + "\",\"reason\":\"Theo biên bản kiểm kê\"}";
    }

    private Reply costing(Plant p, MockHttpServletRequestBuilder request) {
        return call(p, p.maker(), request, ACCOUNTANT);
    }

    private static void assertSheet(
            JsonNode sheet,
            ProductionOrder order,
            String level,
            String total,
            String unit,
            String variance,
            String wip) {
        assertThat(sheet.path("productionOrderId").asString(""))
                .isEqualTo(order.requireId().toString());
        assertThat(sheet.path("level").asString("")).isEqualTo(level);
        assertThat(sheet.path("totalCost").asString("")).isEqualTo(total);
        assertThat(sheet.path("unitCost").asString("")).isEqualTo(unit);
        assertThat(sheet.path("varianceAmount").asString("")).isEqualTo(variance);
        assertThat(sheet.path("closingMaterial").asString("")).isEqualTo(wip);
    }

    private InventoryApi.ProductionFlow flow(Plant p, YearMonth month) {
        return inTenant(p, () -> inventory.productionFlows(month, Set.of(p.frame())))
                .getFirst();
    }

    private static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }

    private void drain() {
        while (processor.processBatch() > 0) {
            // xử lý hết sự kiện đang chờ
        }
    }

    private static void assertCode(Throwable thrown, ErrorCode code) {
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private static <T> T as(Plant p, UUID user, Supplier<T> action, String... permissions) {
        return AsTenantUser.callAsUser(p.tenant(), user, action, permissions);
    }

    private <T> T inTenant(Plant p, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(p.tenant(), () -> tx.execute(status -> action.get())));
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
