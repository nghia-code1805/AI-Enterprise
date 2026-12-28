package vn.mep.accounting.internal.costing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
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
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.gl.FiscalPeriod;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.hr.events.PayrollApproved;
import vn.mep.hr.events.PayrollCostLine;
import vn.mep.inventory.InventoryApi;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.inventory.internal.stock.CostingMethod;
import vn.mep.inventory.internal.stock.CostingPolicyService;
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
import vn.mep.platform.PlatformApi;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.PayrollFixtures;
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
    private static final String[] AUDITOR = {"accounting.inventory-reconciliation:read"};
    private static final String[] PERIODS = {"accounting.period:read", "accounting.period:approve"};
    private static final String[] POLICY = {"inventory.costing-policy:read", "inventory.costing-policy:update"};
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
    CostingPolicyService policies;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    GeneralLedger ledger;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    PlatformApi platform;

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

    /** Bút toán lương theo lệnh đi thẳng vào 622 của lệnh; bảng lương chưa duyệt chặn giá thành. */
    @Test
    void payrollEntersTheCostOfItsOrdersAndMustBeApprovedFirst() {
        Example e = example();
        Plant p = e.p();
        clock.setInstant(Instant.parse("2026-07-03T03:00:00Z"));
        YearMonth june = YearMonth.of(2026, 6);
        UUID draft = inTenant(p, () -> PayrollFixtures.payroll(jdbc, p.tenant(), p.factory(), june, "DRAFT", 0));
        drain();
        String body = body(p, 6, exclusion(p.workshop(), "6278", "800000"), "");
        assertThat(costing(p, postJson(RUNS, body)).messages()).contains("còn 1 bảng lương chưa duyệt");
        inTenant(
                p,
                () -> jdbc.sql("delete from hr.payroll where id = :id")
                        .param("id", draft)
                        .update());

        UUID payroll = inTenant(p, () -> PayrollFixtures.payroll(jdbc, p.tenant(), p.factory(), june, "APPROVED", 1));
        UUID reversal = inTenant(p, () -> PayrollFixtures.payroll(jdbc, p.tenant(), p.factory(), june, "APPROVED", 1));
        publish(p, PayrollApproved.EVENT_TYPE, wages(e, payroll));
        assertThat(costing(p, postJson(RUNS, body)).messages())
                .as("lương đã duyệt nhưng chưa vào sổ cái")
                .contains("1 đang chờ");
        drain();
        assertThat(postedEntry(e, payroll))
                .containsExactlyInAnyOrder("622 K 900000", "622 - 600000", "622 B -100000", "334 - -1400000");
        assertThat(inTenant(
                        p,
                        () -> jdbc.sql("select status from hr.payroll where id = :id")
                                .param("id", payroll)
                                .query(String.class)
                                .single()))
                .isEqualTo("POSTED");
        publish(p, PayrollApproved.EVENT_TYPE_REVERSAL, wages(e, reversal));
        drain();
        assertThat(postedEntry(e, reversal))
                .containsExactlyInAnyOrder("622 K -900000", "622 - -600000", "622 B 100000", "334 - 1400000");

        String run = submittedJune(p);
        assertThat(costing(p, get(run)).body().path("unitsWithoutPayroll").isArray())
                .isTrue();
    }

    private PayrollApproved wages(Example e, UUID payroll) {
        UUID workshop = e.p().workshop();
        return new PayrollApproved(
                PayrollApproved.DOCUMENT_TYPE,
                payroll,
                "BL-2026-000001",
                MONTH_END,
                e.p().factory(),
                List.of(new PayrollCostLine("622", workshop, null, dec("600000"))),
                List.of(new PayrollCostLine("622", workshop, e.k().requireId(), dec("900000"))),
                List.of(),
                List.of(new PayrollCostLine("622", workshop, e.b().requireId(), dec("100000"))),
                dec("1400000"));
    }

    private void publish(Plant p, String type, PayrollApproved event) {
        inTenant(p, () -> {
            platform.publish(type, "hr.payroll", event.documentId(), event);
            return true;
        });
    }

    private List<String> postedEntry(Example e, UUID document) {
        return inTenant(
                e.p(),
                () -> jdbc.sql("""
                                select l.account_code, l.production_order_id, l.debit - l.credit as net
                                from acc.journal_entry e join acc.journal_line l on l.journal_entry_id = e.id
                                where e.source_doc_id = :document
                                """)
                        .param("document", document)
                        .query((rs, row) -> {
                            UUID order = rs.getObject("production_order_id", UUID.class);
                            return rs.getString("account_code") + " "
                                    + (order == null ? "-" : order.equals(e.k().requireId()) ? "K" : "B")
                                    + " " + rs.getBigDecimal("net").toPlainString();
                        })
                        .list());
    }

    @Test
    void movesBetweenWarehousesAndLaterReversalsDoNotChangeWhatTheMonthUsed() {
        Example e = example();
        Plant p = e.p();
        transferFrames(p, DAY, "10");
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

    @Test
    void postingClearsTheCostAccountsAndClosesTheMonth() {
        Example e = example();
        Plant p = e.p();
        StockMove juneReturn = submitMove(p, e.b(), MoveType.MATERIAL_RETURN, line(e.b(), p.screw(), "1"));
        drain();
        clock.setInstant(Instant.parse("2026-07-03T03:00:00Z"));
        closePeriodsUntilJune(p);
        assertThat(closeJune(p)).contains("chi phí sản xuất chưa tính giá thành");

        String uri = submittedJune(p);
        assertThat(closeJune(p)).contains("chứng từ giá thành chưa ghi sổ");
        assertThat(call(p, p.maker(), approval(p, uri), CHIEF).text("code")).isEqualTo("MEP-PLT-SELF-APPROVAL");
        assertThat(approve(p, uri).text("status")).isEqualTo("POSTED");

        assertThat(entry(e, uri, LedgerSource.COSTING))
                .as("bút toán tính tay theo thiết kế GĐ 3 mục 9.6 và 9.9")
                .containsExactlyInAnyOrder(
                        "2026-06-30 632 PX - 800000",
                        "2026-06-30 154 PX K 25000000",
                        "2026-06-30 154 PX B 33700000",
                        "2026-06-30 621 PX B 800000",
                        "2026-06-30 154 NM - 200000",
                        "2026-06-30 155 NM - 600000",
                        "2026-06-30 621 PX K -20000000",
                        "2026-06-30 621 PX B -26800000",
                        "2026-06-30 622 PX K -3000000",
                        "2026-06-30 622 PX B -4000000",
                        "2026-06-30 6271 PX B -300000",
                        "2026-06-30 6277 NM - -4600000",
                        "2026-06-30 6278 PX - -800000",
                        "2026-06-30 154 PX K -1000000",
                        "2026-06-30 154 PX B -600000");
        assertThat(entry(e, uri, LedgerSource.COSTING_LATE))
                .as("chưa có hàng nào rời kho")
                .isEmpty();
        assertThat(costBalances(p)).as("621, 622, 627").isEmpty();
        assertThat(value(p, p.frame(), p.warehouse())).isEqualTo("5000000");
        assertThat(value(p, p.chair(), p.warehouse())).isEqualTo("27000000");
        JsonNode wip = assertReconciled(p, MONTH_END).path("workInProgress");
        assertThat(wip.size()).isEqualTo(1);
        assertThat(wip.path(0).path("docNo").asString("")).isEqualTo(e.b().getDocNo());
        assertThat(wip.path(0).path("balance").asString("")).isEqualTo("6700000");
        assertReconciled(p, LocalDate.of(2026, 7, 3));
        assertThat(closeJune(p)).as("chỉ còn chờ kết chuyển 632").doesNotContain("giá thành");

        assertCode(
                catchThrowable(() -> as(p, p.checker(), () -> approveOnce(juneReturn), APPROVER)),
                AccountingErrorCode.COSTING_CLOSED);
        ProductionOrder open = as(p, p.maker(), () -> orders.get(e.b().requireId()), PLANNER);
        assertCode(
                catchThrowable(() -> as(
                        p,
                        p.maker(),
                        () -> orders.close(
                                open.requireId(),
                                Objects.requireNonNull(open.getVersion()),
                                MONTH_END,
                                "Đóng lệnh lùi ngày"),
                        PLANNER)),
                AccountingErrorCode.COSTING_CLOSED);
        postMove(p, LocalDate.of(2026, 7, 1), e.b(), MoveType.MATERIAL_RETURN, line(e.b(), p.screw(), "2"));
    }

    /** Sau cuối tháng: 5 khung sang kho khác, 10 khung vào lệnh mới, thêm 10 khung mới nhập. Bình quân không tách được khung cũ và mới. */
    @Test
    void goodsThatLeftAfterMonthEndCarryTheirVarianceUnderMovingAverage() {
        Example e = example();
        String uri = costedAfterFramesMoved(e);
        assertThat(entry(e, uri, LedgerSource.COSTING_LATE))
                .containsExactlyInAnyOrder(
                        "2026-07-03 154 NM - 16667", "2026-07-03 154 NM - -50000", "2026-07-03 621 PX ? 33333");
        assertThat(value(e.p(), e.p().frame(), e.p().warehouse())).isEqualTo("3750000");
        assertThat(value(e.p(), e.p().frame(), e.p().store())).isEqualTo("1216667");
        assertBooksAgree(e.p());
    }

    @Test
    void goodsThatLeftAfterMonthEndCarryTheirVarianceUnderFifo() {
        Plant p = plant();
        long version = as(p, p.maker(), () -> policies.current().version(), POLICY);
        as(p, p.maker(), () -> policies.change(version, CostingMethod.FIFO), POLICY);
        Example e = example(p);
        String uri = costedAfterFramesMoved(e);
        assertThat(entry(e, uri, LedgerSource.COSTING_LATE))
                .containsExactlyInAnyOrder(
                        "2026-07-03 154 NM - 50000", "2026-07-03 154 NM - -150000", "2026-07-03 621 PX ? 100000");
        assertThat(value(p, p.frame(), p.warehouse()))
                .as("lớp cũ 5 khung có chênh lệch, lớp mới 10 khung còn giá tạm")
                .isEqualTo("3650000");
        assertThat(value(p, p.frame(), p.store())).isEqualTo("1250000");
        assertBooksAgree(p);
    }

    /** Chốt tháng 6 vào tháng 8: lệnh nhận khung đã đóng trong tháng 7 nên không còn kỳ giá thành nào nhận phần của nó. */
    @Test
    void theShareOfAnOrderClosedInAnEarlierMonthGoesToCostOfSales() {
        Example e = example();
        Plant p = e.p();
        ProductionOrder c = framesMovedInJuly(e);
        as(
                p,
                p.maker(),
                () -> orders.close(
                        c.requireId(),
                        Objects.requireNonNull(orders.get(c.requireId()).getVersion()),
                        LocalDate.of(2026, 7, 2),
                        "Dừng sản xuất"),
                PLANNER);
        clock.setInstant(Instant.parse("2026-08-03T03:00:00Z"));
        String uri = submittedJune(p);
        approve(p, uri);
        assertThat(entry(e, uri, LedgerSource.COSTING_LATE))
                .containsExactlyInAnyOrder(
                        "2026-08-03 154 NM - 16667", "2026-08-03 154 NM - -50000", "2026-08-03 632 - - 33333");
        assertBooksAgree(p);
        assertReconciled(p, LocalDate.of(2026, 8, 3));
    }

    @Test
    void aReversedMonthReopensAndIsCostedAgainWithTheSameFigures() {
        Example e = example();
        Plant p = e.p();
        String uri = costedAfterFramesMoved(e);
        clock.setInstant(Instant.parse("2026-07-04T03:00:00Z"));

        Reply reversal = costing(p, postJson(uri + "/reverse", "{}"));
        assertThat(reversal.status()).as(reversal.body().toString()).isEqualTo(201);
        String reversalUri = RUNS + "/" + reversal.text("id");
        assertThat(costing(p, postJson(uri + "/reverse", "{}")).text("code")).isEqualTo("MEP-ACC-ALREADY-REVERSED");
        assertThat(costing(
                                p,
                                postJson(reversalUri + "/recalculate", "{}")
                                        .header("If-Match", Objects.requireNonNull(reversal.etag())))
                        .text("code"))
                .isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");
        assertThat(costing(p, postJson(reversalUri + "/submit", "{}")).text("status"))
                .isEqualTo("PENDING_APPROVAL");
        assertThat(perform(approval(p, reversalUri)
                                .with(authentication(TestPrincipals.userWithoutMfa(p.tenant(), p.checker(), CHIEF))))
                        .text("code"))
                .isEqualTo("MEP-PLT-MFA-REQUIRED");
        assertThat(approve(p, reversalUri).text("status")).isEqualTo("POSTED");

        assertThat(value(p, p.frame(), p.warehouse())).as("về giá tạm").isEqualTo("3600000");
        assertThat(value(p, p.frame(), p.store())).isEqualTo("1200000");
        assertThat(value(p, p.chair(), p.warehouse())).isEqualTo("26400000");
        assertThat(costBalances(p)).as("chi phí của tháng trở lại").isNotEmpty();
        assertBooksAgree(p);

        String again = submittedJune(p);
        assertThat(approve(p, again).text("totalCost")).isEqualTo("52000000");
        assertThat(entry(e, again, LedgerSource.COSTING))
                .containsExactlyInAnyOrderElementsOf(entry(e, uri, LedgerSource.COSTING));
        assertThat(value(p, p.frame(), p.warehouse())).isEqualTo("3750000");
        assertBooksAgree(p);
    }

    @Test
    void theNextMonthStartsFromTheClosingWorkInProgressAndANegativeVarianceLowersStock() {
        Example e = example();
        Plant p = e.p();
        drain();
        clock.setInstant(Instant.parse("2026-07-03T03:00:00Z"));
        String june = submittedJune(p);
        approve(p, june);

        LocalDate july = LocalDate.of(2026, 7, 10);
        clock.setInstant(Instant.parse("2026-07-10T03:00:00Z"));
        postMove(p, july, e.b(), MoveType.PRODUCTION_RECEIPT, product(e.b(), "20"));
        as(
                p,
                p.maker(),
                () -> orders.close(
                        e.b().requireId(),
                        Objects.requireNonNull(orders.get(e.b().requireId()).getVersion()),
                        july,
                        null),
                PLANNER);
        cost(p, "622", "1000000", e.b(), LocalDate.of(2026, 7, 31));
        drain();
        clock.setInstant(Instant.parse("2026-08-03T03:00:00Z"));
        Reply created = costing(p, postJson(RUNS, body(p, 7, "", "")));
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        String uri = RUNS + "/" + created.text("id");
        JsonNode sheet = costing(p, get(uri)).body().path("sheets").path(0);
        assertThat(sheet.path("openingMaterial").asString("")).isEqualTo("6700000");
        assertSheet(sheet, e.b(), "0", "7700000", "385000.0000", "-1100000", "0");
        assertThat(costing(p, postJson(june + "/reverse", "{}")).messages()).contains("tháng sau đã có");

        costing(p, postJson(uri + "/submit", "{}"));
        assertThat(approve(p, uri).text("status")).isEqualTo("POSTED");
        assertThat(entry(e, uri, LedgerSource.COSTING))
                .containsExactlyInAnyOrder(
                        "2026-07-31 154 PX B 2100000", "2026-07-31 622 PX B -1000000", "2026-07-31 155 NM - -1100000");
        assertThat(assertReconciled(p, LocalDate.of(2026, 7, 31))
                        .path("workInProgress")
                        .size())
                .as("mọi lệnh đã đóng, không còn dở dang")
                .isZero();
        assertThat(value(p, p.chair(), p.warehouse()))
                .as("27.000.000 + 7.700.000")
                .isEqualTo("34700000");
        assertReconciled(p, MONTH_END);
    }

    /**
     * FIFO: 60 ghế tháng 6 đã có giá thành 27.000.000. Tháng 7 làm 20 ghế, giá tạm 8.800.000, giá thành 7.700.000. Đầu tháng 8 chuyển 60
     * ghế cũ đi trước khi chốt tháng 7: chênh lệch −1.100.000 vẫn thuộc về 20 ghế mới còn trong kho, không theo ghế cũ.
     */
    @Test
    void underFifoTheVarianceStaysWithTheGoodsMadeInTheMonth() {
        Plant p = plant();
        long version = as(p, p.maker(), () -> policies.current().version(), POLICY);
        as(p, p.maker(), () -> policies.change(version, CostingMethod.FIFO), POLICY);
        Example e = example(p);
        drain();
        clock.setInstant(Instant.parse("2026-07-03T03:00:00Z"));
        approve(p, submittedJune(p));
        LocalDate july = LocalDate.of(2026, 7, 10);
        clock.setInstant(Instant.parse("2026-07-10T03:00:00Z"));
        postMove(p, july, e.b(), MoveType.PRODUCTION_RECEIPT, product(e.b(), "20"));
        as(
                p,
                p.maker(),
                () -> orders.close(
                        e.b().requireId(),
                        Objects.requireNonNull(orders.get(e.b().requireId()).getVersion()),
                        july,
                        null),
                PLANNER);
        cost(p, "622", "1000000", e.b(), LocalDate.of(2026, 7, 31));
        clock.setInstant(Instant.parse("2026-08-01T03:00:00Z"));
        transfer(p, p.chair(), LocalDate.of(2026, 8, 1), "60");
        drain();
        assertThat(value(p, p.chair(), p.store())).isEqualTo("27000000");
        assertThat(value(p, p.chair(), p.warehouse())).isEqualTo("8800000");

        clock.setInstant(Instant.parse("2026-08-03T03:00:00Z"));
        Reply created = costing(p, postJson(RUNS, body(p, 7, "", "")));
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        String uri = RUNS + "/" + created.text("id");
        costing(p, postJson(uri + "/submit", "{}"));
        assertThat(approve(p, uri).text("status")).isEqualTo("POSTED");

        assertThat(value(p, p.chair(), p.store())).as("60 ghế tháng 6").isEqualTo("27000000");
        assertThat(value(p, p.chair(), p.warehouse())).as("20 ghế tháng 7").isEqualTo("7700000");
        assertThat(entry(e, uri, LedgerSource.COSTING_LATE)).isEmpty();
        assertBooksAgree(p);
        assertReconciled(p, LocalDate.of(2026, 7, 31));
    }

    @Test
    void aStockMoveAndTheCostingOfItsMonthCannotBothBePosted() {
        Example e = example();
        Plant p = e.p();
        StockMove late = submitMove(p, e.b(), MoveType.MATERIAL_RETURN, line(e.b(), p.screw(), "1"));
        drain();
        clock.setInstant(Instant.parse("2026-07-03T03:00:00Z"));
        String uri = submittedJune(p);
        MockHttpServletRequestBuilder approval = approval(p, uri);

        AtomicInteger next = new AtomicInteger();
        List<Concurrency.Outcome<String>> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(40), () -> {
            if (next.getAndIncrement() == 0) {
                Reply reply = call(p, p.checker(), approval, CHIEF);
                return reply.status() == 200 ? "GIÁ THÀNH" : reply.text("code");
            }
            try {
                as(p, p.checker(), () -> approveOnce(late), APPROVER);
                return "PHIẾU KHO";
            } catch (BusinessException rejected) {
                return rejected.errorCode().code();
            }
        });
        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        List<String> results = outcomes.stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .toList();
        if (results.contains("GIÁ THÀNH")) {
            assertThat(results).containsExactlyInAnyOrder("GIÁ THÀNH", "MEP-ACC-COSTING-CLOSED");
        } else {
            assertThat(results).containsExactlyInAnyOrder("PHIẾU KHO", "MEP-ACC-COSTING-INVALID");
        }
        drain();
        assertReconciled(p, MONTH_END);
    }

    // ---- ghi sổ ----

    /** Chứng từ tháng 6 của ví dụ, đã trình: 4.600.000 của nhà máy chia theo 621, 800.000 của phân xưởng là phần vượt mức. */
    private String submittedJune(Plant p) {
        costing(
                p,
                postJson(
                        "/api/cost-allocation-bases",
                        "{\"orgUnitId\":\"" + p.factory()
                                + "\",\"element\":\"OVERHEAD\",\"basis\":\"MATERIAL_COST\"}"));
        Reply created = costing(p, postJson(RUNS, body(p, 6, exclusion(p.workshop(), "6278", "800000"), "")));
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        String uri = RUNS + "/" + created.text("id");
        assertThat(costing(p, postJson(uri + "/submit", "{}")).text("status")).isEqualTo("PENDING_APPROVAL");
        return uri;
    }

    private MockHttpServletRequestBuilder approval(Plant p, String uri) {
        String etag = Objects.requireNonNull(costing(p, get(uri)).etag());
        return postJson(uri + "/approve", "{\"comment\":\"Đồng ý\"}").header("If-Match", etag);
    }

    private Reply approve(Plant p, String uri) {
        Reply reply = call(p, p.checker(), approval(p, uri), CHIEF);
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return reply;
    }

    private String costedAfterFramesMoved(Example e) {
        framesMovedInJuly(e);
        clock.setInstant(Instant.parse("2026-07-03T03:00:00Z"));
        String uri = submittedJune(e.p());
        approve(e.p(), uri);
        return uri;
    }

    /** Trả lệnh đã nhận 10 khung. */
    private ProductionOrder framesMovedInJuly(Example e) {
        Plant p = e.p();
        LocalDate july = LocalDate.of(2026, 7, 2);
        clock.setInstant(Instant.parse("2026-07-02T03:00:00Z"));
        transferFrames(p, july, "5");
        ProductionOrder c = openOrder(p, july, p.chair(), "10");
        postMove(p, july, c, MoveType.PRODUCTION_ISSUE, line(c, p.frame(), "10"));
        ProductionOrder more = openOrder(p, july, p.frame(), "10");
        postMove(p, july, more, MoveType.PRODUCTION_RECEIPT, product(more, "10"));
        drain();
        return c;
    }

    private void transferFrames(Plant p, LocalDate date, String quantity) {
        transfer(p, p.frame(), date, quantity);
    }

    private void transfer(Plant p, UUID item, LocalDate date, String quantity) {
        StockMoveService.LineInput line = new StockMoveService.LineInput(
                null, item, p.piece(), dec(quantity), null, null, null, null, null, null);
        StockMove draft = as(
                p,
                p.maker(),
                () -> moves.create(new StockMoveService.ManualInput(
                        MoveType.TRANSFER, date, p.warehouse(), p.store(), "Chuyển kho", List.of(line))),
                PLANNER);
        approveMove(p, as(p, p.maker(), () -> moves.submit(draft.requireId(), null), PLANNER));
    }

    /** Dòng bút toán: ngày, tài khoản, đơn vị (PX, NM), lệnh (K, B, ? là lệnh khác), số tiền (Có là số âm). */
    private List<String> entry(Example e, String uri, LedgerSource source) {
        Plant p = e.p();
        return inTenant(
                p,
                () -> jdbc.sql("""
                                select e.entry_date, l.account_code, l.org_unit_id, l.production_order_id, l.debit - l.credit as net
                                from acc.journal_entry e join acc.journal_line l on l.journal_entry_id = e.id
                                where e.source_type = :source and e.source_doc_id = :run order by l.line_no
                                """)
                        .param("source", source.name())
                        .param("run", UUID.fromString(uri.substring(uri.lastIndexOf('/') + 1)))
                        .query((rs, row) -> {
                            UUID unit = rs.getObject("org_unit_id", UUID.class);
                            UUID order = rs.getObject("production_order_id", UUID.class);
                            return rs.getString("entry_date") + " " + rs.getString("account_code") + " "
                                    + (p.workshop().equals(unit)
                                            ? "PX"
                                            : p.factory().equals(unit) ? "NM" : "-") + " "
                                    + (order == null
                                            ? "-"
                                            : order.equals(e.k().requireId())
                                                    ? "K"
                                                    : order.equals(e.b().requireId()) ? "B" : "?")
                                    + " " + rs.getBigDecimal("net").toPlainString();
                        })
                        .list());
    }

    /** Số dư 621, 622, 627 khác 0 cuối tháng 6. */
    private List<String> costBalances(Plant p) {
        return inTenant(
                p,
                () -> jdbc.sql("""
                                select l.account_code from acc.journal_line l join acc.journal_entry e on e.id = l.journal_entry_id
                                where l.system_code in ('621', '622', '627') and e.entry_date <= :date
                                group by l.account_code, l.org_unit_id, l.production_order_id
                                having sum(l.debit) <> sum(l.credit)
                                """).param("date", MONTH_END).query(String.class).list());
    }

    private String value(Plant p, UUID item, UUID warehouse) {
        return inTenant(p, () -> inventory.onHand(item, warehouse).value().toPlainString());
    }

    /** Sổ kho bằng sổ cái ở cuối ngày {@code date}. */
    private JsonNode assertReconciled(Plant p, LocalDate date) {
        JsonNode body = call(p, p.maker(), get("/api/inventory-reconciliation?date=" + date), AUDITOR)
                .body();
        assertThat(body.path("matched").asBoolean(false))
                .as("đối chiếu ngày " + date + ": " + body)
                .isTrue();
        return body;
    }

    private void assertBooksAgree(Plant p) {
        for (int day = 0; day <= 4; day++) {
            assertReconciled(p, MONTH_END.plusDays(day));
        }
    }

    private void closePeriodsUntilJune(Plant p) {
        as(
                p,
                p.checker(),
                () -> {
                    periods.list(2026).stream()
                            .filter(period -> period.getEndDate().isBefore(MONTH_END))
                            .forEach(period ->
                                    periods.close(period.requireId(), Objects.requireNonNull(period.getVersion())));
                    return true;
                },
                PERIODS);
    }

    /** Lý do kỳ tháng 6 chưa khóa được. */
    private String closeJune(Plant p) {
        Throwable refused = catchThrowable(() -> as(
                p,
                p.checker(),
                () -> {
                    FiscalPeriod june = periods.list(2026).get(5);
                    return periods.close(june.requireId(), Objects.requireNonNull(june.getVersion()));
                },
                PERIODS));
        assertCode(refused, AccountingErrorCode.PERIOD_HAS_PENDING);
        return Objects.requireNonNull(refused.getMessage());
    }

    // ---- dữ liệu ----

    private Example example() {
        return example(plant());
    }

    private Example example(Plant p) {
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
                    UUID factory = orgUnits.create("NM", "Nhà máy", OrgUnitType.FACTORY, root, null, null, null)
                            .requireId();
                    UUID workshop = orgUnits.create("PX", "Phân xưởng", OrgUnitType.WORKSHOP, factory, null, null, null)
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
        return openOrder(p, DAY, item, quantity);
    }

    private ProductionOrder openOrder(Plant p, LocalDate date, UUID item, String quantity) {
        ProductionOrder submitted = as(
                p,
                p.maker(),
                () -> orders.submit(
                        orders.create(new ProductionOrderService.OrderContent(
                                        p.workshop(),
                                        date,
                                        item,
                                        dec(quantity),
                                        p.warehouse(),
                                        p.warehouse(),
                                        date,
                                        date.plusDays(15),
                                        "Lệnh thử",
                                        null,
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
        return submitMove(p, DAY, order, type, lines);
    }

    private StockMove submitMove(
            Plant p, LocalDate date, ProductionOrder order, MoveType type, StockMoveService.LineInput... lines) {
        return as(
                p,
                p.maker(),
                () -> {
                    StockMove draft = moves.createFromSource(new StockMoveService.SourceInput(
                            ProductionOrder.DOCUMENT_TYPE, order.requireId(), type, date, null, List.of(lines)));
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
        return postMove(p, DAY, order, type, lines);
    }

    private StockMove postMove(
            Plant p, LocalDate date, ProductionOrder order, MoveType type, StockMoveService.LineInput... lines) {
        return approveMove(p, submitMove(p, date, order, type, lines));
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
        return perform(request.with(authentication(TestPrincipals.user(p.tenant(), user, permissions))));
    }

    private Reply perform(MockHttpServletRequestBuilder request) {
        try {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
