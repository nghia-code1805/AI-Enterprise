package vn.mep.manufacturing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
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
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.hr.PieceworkSource;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.PayrollMonths;
import vn.mep.hr.internal.personnel.Employee;
import vn.mep.hr.internal.personnel.Employee.Employment;
import vn.mep.hr.internal.personnel.EmployeeService;
import vn.mep.hr.internal.personnel.EmployeeStatus;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.manufacturing.ProductionActivity;
import vn.mep.manufacturing.internal.bom.Bom;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.manufacturing.internal.bom.BomService;
import vn.mep.manufacturing.internal.order.ProductionOrder;
import vn.mep.manufacturing.internal.order.ProductionOrderService;
import vn.mep.manufacturing.internal.planning.PlannedCostService;
import vn.mep.manufacturing.internal.routing.Routing;
import vn.mep.manufacturing.internal.routing.RoutingService;
import vn.mep.manufacturing.internal.setting.ProductionSettingService;
import vn.mep.manufacturing.internal.shopfloor.OperationReport;
import vn.mep.manufacturing.internal.shopfloor.OperationReportService;
import vn.mep.manufacturing.internal.shopfloor.OperationReportService.LineInput;
import vn.mep.manufacturing.internal.workcenter.WorkCenterService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.org.OrgUnitService;
import vn.mep.masterdata.internal.org.OrgUnitType;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.CostingFixtures;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.PayrollFixtures;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Phiếu báo công đoạn (GĐ 3 lát 2, thiết kế GĐ 3 mục 6, ADR 0054) trên PostgreSQL thật: sản lượng theo công đoạn, đảo phiếu, đóng lệnh và số
 * theo tháng cho giá thành. Lệnh mẫu 100 ghế, hai công đoạn Cắt (khoán 10.000) và Lắp (khoán 15.000).
 */
@MepWorkerIntegrationTest
class OperationReportIT {

    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private static final String[] FOREMAN = {
        "manufacturing.order:read",
        "manufacturing.order:create",
        "manufacturing.order:cancel",
        "manufacturing.operation-report:read",
        "manufacturing.operation-report:create",
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update"
    };
    private static final String[] DIRECTOR = {
        "manufacturing.order:read",
        "manufacturing.order:approve",
        "manufacturing.operation-report:read",
        "manufacturing.operation-report:approve",
        "manufacturing.plan:update",
        "inventory.stock-move:read",
        "inventory.stock-move:approve"
    };
    private static final String[] SETUP = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.org-unit:create",
        "masterdata.warehouse:create",
        "hr.employee:create",
        "hr.employee:update",
        "manufacturing.work-center:create",
        "manufacturing.bom:create",
        "manufacturing.bom:update",
        "manufacturing.routing:create",
        "manufacturing.routing:update",
        "manufacturing.planned-cost:create"
    };

    @Autowired
    OperationReportService reports;

    @Autowired
    ProductionOrderService orders;

    @Autowired
    ProductionSettingService settings;

    @Autowired
    ManufacturingApi manufacturing;

    @Autowired
    PayrollMonths payrollMonths;

    @Autowired
    StockMoveService moves;

    @Autowired
    EmployeeService employees;

    @Autowired
    BomService boms;

    @Autowired
    RoutingService routings;

    @Autowired
    WorkCenterService workCenters;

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
    DocumentIntegrityJob integrityJob;

    @Autowired
    PieceworkSource piecework;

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
            UUID workshop,
            UUID otherWorkshop,
            UUID chair,
            UUID warehouse,
            UUID an,
            UUID binh,
            UUID retired,
            UUID foreman,
            UUID director) {}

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

    // ---- vòng đời ----

    @Test
    void aReportIsPostedByAnotherPersonAndAddsToTheOrder() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        String body = "{\"orgUnitId\":\"" + p.workshop()
                + "\",\"docDate\":\"2026-06-15\",\"shift\":\" Ca 1 \",\"lines\":["
                + jsonLine(cut(order), p.an(), "\"laborHours\":\"8\",\"machineHours\":\"6.5\",\"goodQuantity\":\"60\"")
                + ","
                + jsonLine(
                        cut(order), p.binh(), "\"laborHours\":\"8\",\"goodQuantity\":\"30\",\"rejectedQuantity\":\"4\"")
                + "," + jsonLine(assemble(order), p.an(), "\"goodQuantity\":\"33.5\"") + "]}";
        Reply created = call(p, p.foreman(), postJson("/api/operation-reports", body), FOREMAN);
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        assertThat(created.text("shift")).isEqualTo("Ca 1");
        JsonNode third = created.body().path("lines").path(2);
        assertThat(third.path("pieceRate").asString("")).isEqualTo("15000.0000");
        assertThat(third.path("pieceAmount").asString("")).isEqualTo("502500");
        assertThat(third.path("productionOrderId").asString(""))
                .isEqualTo(order.requireId().toString());
        String uri = "/api/operation-reports/" + created.text("id");

        Reply submitted = call(p, p.foreman(), postJson(uri + "/submit", "{}"), FOREMAN);
        assertThat(submitted.text("status")).isEqualTo("PENDING_APPROVAL");
        assertThat(call(p, p.foreman(), approval(uri, submitted), DIRECTOR).text("code"))
                .isEqualTo("MEP-PLT-SELF-APPROVAL");
        assertThat(call(p, p.director(), approval(uri, submitted), FOREMAN).status())
                .as("thiếu quyền duyệt")
                .isEqualTo(403);
        assertThat(good(p, order)).containsExactly("0", "0");

        Reply posted = call(p, p.director(), approval(uri, submitted), DIRECTOR);
        assertThat(posted.status()).as(posted.body().toString()).isEqualTo(200);
        assertThat(posted.text("status")).isEqualTo("POSTED");
        assertThat(posted.text("docNo")).isEqualTo("PBCD-2026-000001");
        Reply progress = call(p, p.foreman(), get("/api/production-orders/" + order.requireId()), FOREMAN);
        assertThat(progress.body()
                        .path("operations")
                        .path(0)
                        .path("goodQuantity")
                        .asString(""))
                .isEqualTo("90.0000");
        assertThat(progress.body()
                        .path("operations")
                        .path(0)
                        .path("rejectedQuantity")
                        .asString(""))
                .isEqualTo("4.0000");
        assertThat(good(p, order)).containsExactly("90", "33.5");

        assertThat(call(p, p.foreman(), delete(uri).header("If-Match", Objects.requireNonNull(posted.etag())), FOREMAN)
                        .text("code"))
                .isEqualTo("MEP-PLT-DOCUMENT-INVALID-STATE");
        assertThat(call(p, p.foreman(), get(uri + "/history"), FOREMAN).body())
                .as("ghi sổ không để lại lần sửa nào sau khi duyệt")
                .extracting(event -> event.path("action").asString(""))
                .containsExactly("EDIT", "SUBMIT", "APPROVE");
        Plant other = plant();
        assertThat(call(other, other.foreman(), get(uri), FOREMAN).status())
                .as("doanh nghiệp khác không thấy phiếu")
                .isEqualTo(404);
        assertNoIntegrityIssue(p);
    }

    @Test
    void aReportOfAMonthWhoseCostingIsClosedCannotBePosted() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        OperationReport submitted = submit(p, DAY, "1", line(cut(order), p.an(), "50"));
        inTenant(p, () -> {
            CostingFixtures.closeMonth(jdbc, p.tenant(), YearMonth.from(DAY));
            return true;
        });
        assertThatThrownBy(() -> approve(p, submitted))
                .satisfies(e -> assertCode(e, AccountingErrorCode.COSTING_CLOSED));
        assertThat(good(p, order)).as("số đếm của lệnh không đổi").containsOnly("0");
    }

    @Test
    void aMonthWhosePayrollIsApprovedRefusesReportsOfItsPeople() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        OperationReport posted = post(p, DAY, "1", line(cut(order), p.an(), "10"));
        OperationReport waiting = submit(p, DAY, "2", line(cut(order), p.an(), "20"));
        OperationReport draft = create(p, DAY, "3", line(cut(order), p.an(), "30"));
        inTenant(
                p,
                () -> PayrollFixtures.payroll(
                        jdbc, p.tenant(), p.workshop(), YearMonth.from(DAY), "APPROVED", 1, p.an()));
        assertThatThrownBy(() -> approve(p, waiting)).satisfies(e -> assertCode(e, HrErrorCode.PAYROLL_CLOSED));
        assertThatThrownBy(() -> as(p, p.foreman(), () -> reports.submit(draft.requireId(), null), FOREMAN))
                .satisfies(e -> assertCode(e, HrErrorCode.PAYROLL_CLOSED));
        assertThatThrownBy(() -> reversal(p, posted, DAY)).satisfies(e -> assertCode(e, HrErrorCode.PAYROLL_CLOSED));
        assertThat(reversal(p, posted, DAY.plusMonths(1)).getStatus())
                .as("đảo vào tháng sau: tháng đó trừ lại tiền khoán")
                .isEqualTo(DocumentStatus.PENDING_APPROVAL);
        post(p, DAY, "4", line(cut(order), p.binh(), "5"));
    }

    @Test
    void aReportWaitsForThePayrollThatIsBeingApproved() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        OperationReport waiting = submit(p, DAY, "1", line(cut(order), p.an(), "20"));
        CountDownLatch locked = new CountDownLatch(1);
        AtomicBoolean payrollFirst = new AtomicBoolean(true);
        List<Concurrency.Outcome<String>> outcomes = Concurrency.runTogether(2, TIMEOUT, () -> {
            if (payrollFirst.getAndSet(false)) {
                return inTenant(p, () -> {
                    payrollMonths.lockForApproval(YearMonth.from(DAY));
                    locked.countDown();
                    pause();
                    PayrollFixtures.payroll(jdbc, p.tenant(), p.workshop(), YearMonth.from(DAY), "APPROVED", 1, p.an());
                    return "payroll";
                });
            }
            locked.await();
            approve(p, waiting);
            return "report";
        });
        assertThat(outcomes)
                .filteredOn(outcome -> outcome.value() == null)
                .singleElement()
                .satisfies(outcome -> assertCode(Objects.requireNonNull(outcome.error()), HrErrorCode.PAYROLL_CLOSED));
        assertThat(good(p, order)).as("số đếm của lệnh không đổi").containsOnly("0");
    }

    /** Đủ lâu để phiếu báo tới chỗ chờ khóa tháng lương. */
    private static void pause() {
        try {
            Thread.sleep(500);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aReturnedReportCanBeRewrittenWithFewerLines() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        OperationReport report =
                submit(p, DAY, "1", line(cut(order), p.an(), "50"), line(assemble(order), p.an(), "50"));
        // Người trả về không duyệt lại được chính phiếu đó (ADR 0022): một người duyệt khác trả về.
        OperationReport draft = as(
                p,
                UUID.randomUUID(),
                () -> reports.returnToDraft(report.requireId(), version(report), "Sai số công đoạn lắp"),
                DIRECTOR);
        OperationReport updated = as(
                p,
                p.foreman(),
                () -> reports.update(
                        draft.requireId(), version(draft), content(p, DAY, "2", line(cut(order), p.binh(), "40"))),
                FOREMAN);
        assertThat(updated.sortedLines()).singleElement().satisfies(l -> {
            assertThat(l.getEmployeeId()).isEqualTo(p.binh());
            assertThat(l.getPieceAmount()).isEqualByComparingTo("400000");
        });
        assertThatThrownBy(() -> as(
                        p,
                        p.foreman(),
                        () -> reports.update(
                                draft.requireId(), version(draft), content(p, DAY, "2", line(cut(order), p.an(), "1"))),
                        FOREMAN))
                .as("phiên bản cũ")
                .satisfies(e -> assertCode(e, CommonErrorCode.CONFLICT));
        approve(p, as(p, p.foreman(), () -> reports.submit(draft.requireId(), null), FOREMAN));
        assertThat(good(p, order)).containsExactly("40", "0");
    }

    // ---- kiểm nội dung ----

    @Test
    void linesMustFitTheWorkshopTheOrderAndTheEmployee() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        assertInvalid(p, p.otherWorkshop(), DAY, line(cut(order), p.an(), "1"));
        assertInvalid(p, p.workshop(), DAY.minusDays(1), line(cut(order), p.an(), "1"));
        assertInvalid(p, p.workshop(), DAY, line(cut(order), p.retired(), "1"));
        assertInvalid(p, p.workshop(), DAY, line(cut(order), UUID.randomUUID(), "1"));
        assertInvalid(p, p.workshop(), DAY, line(UUID.randomUUID(), p.an(), "1"));
        assertInvalid(p, p.workshop(), DAY, line(cut(order), p.an(), "0"));
        assertInvalid(p, p.workshop(), DAY, line(cut(order), p.an(), "-1"));
        assertInvalid(p, p.workshop(), DAY, line(cut(order), p.an(), "1"), line(cut(order), p.an(), "2"));

        ProductionOrder draft = as(p, p.foreman(), () -> orders.create(orderContent(p, "10")), FOREMAN);
        assertThatThrownBy(() -> create(p, DAY, "1", line(cut(draft), p.an(), "1")))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.ORDER_NOT_OPEN));
        assertThatThrownBy(() -> AsTenantUser.callWithScopedGrants(
                        p.tenant(),
                        p.foreman(),
                        p.otherWorkshop(),
                        () -> reports.create(content(p, DAY, "1", line(cut(order), p.an(), "1"))),
                        FOREMAN))
                .as("quyền giao ở phân xưởng khác")
                .satisfies(e -> assertCode(e, CommonErrorCode.FORBIDDEN));
    }

    @Test
    void anEmployeeWhoLeavesWhileTheReportWaitsStopsTheApproval() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        OperationReport report = submit(p, DAY, "1", line(cut(order), p.an(), "1"));
        retire(p, p.an());
        assertThatThrownBy(() -> approve(p, report))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.REPORT_INVALID));
        assertThat(good(p, order)).containsExactly("0", "0");
    }

    @Test
    void aShiftHasOneReportUntilItIsReversed() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        OperationReport first = post(p, DAY, "Ca 1", line(cut(order), p.an(), "10"));
        assertThatThrownBy(() -> create(p, DAY, "CA 1", line(cut(order), p.an(), "10")))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.REPORT_DUPLICATE));
        create(p, DAY, "Ca 2", line(cut(order), p.an(), "10"));
        create(p, DAY.plusDays(1), "Ca 1", line(cut(order), p.an(), "10"));
        OperationReport reversal = reversal(p, first, DAY);
        assertThatThrownBy(() -> create(p, DAY, "Ca 1", line(cut(order), p.an(), "12")))
                .as("phiếu đảo chưa duyệt")
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.REPORT_DUPLICATE));
        approve(p, reversal);
        post(p, DAY, "Ca 1", line(cut(order), p.an(), "12"));
        assertThat(good(p, order)).containsExactly("12", "0");
    }

    // ---- sản lượng ----

    @Test
    void anOperationCannotPassThePreviousOneNorTheOrder() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        OperationReport ahead = submit(p, DAY, "1", line(assemble(order), p.an(), "60"));
        assertThatThrownBy(() -> approve(p, ahead))
                .as("chưa cắt cái nào")
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.REPORT_EXCEEDS));
        post(p, DAY, "2", line(cut(order), p.an(), "40"), line(cut(order), p.binh(), "20"));
        approve(p, ahead);
        assertThat(good(p, order)).containsExactly("60", "60");

        OperationReport tooMany = submit(p, DAY, "3", line(cut(order), p.an(), "41"));
        assertThatThrownBy(() -> approve(p, tooMany))
                .as("60 + 41 > 100")
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.REPORT_EXCEEDS));
        as(
                p,
                p.director(),
                () -> settings.change(0, new ProductionSettingService.Limits(BigDecimal.ONE, BigDecimal.ZERO)),
                DIRECTOR);
        approve(p, tooMany);
        assertThat(good(p, order)).as("cho phép vượt 1%").containsExactly("101", "60");
    }

    @Test
    void twoReportsApprovedAtOnceCannotBothPassThePreviousOperation() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        post(p, DAY, "1", line(cut(order), p.an(), "100"));
        Queue<OperationReport> waiting = new ConcurrentLinkedQueue<>(List.of(
                submit(p, DAY, "2", line(assemble(order), p.an(), "60")),
                submit(p, DAY, "3", line(assemble(order), p.binh(), "60"))));
        List<Concurrency.Outcome<OperationReport>> outcomes =
                Concurrency.runTogether(2, TIMEOUT, () -> approve(p, Objects.requireNonNull(waiting.poll())));
        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(outcome -> !outcome.isSuccess())
                .singleElement()
                .satisfies(outcome ->
                        assertCode(Objects.requireNonNull(outcome.error()), ManufacturingErrorCode.REPORT_EXCEEDS));
        assertThat(good(p, order)).containsExactly("100", "60");
    }

    // ---- đảo ----

    @Test
    void aReversalIsBlockedWhileALaterStepUsesTheOutput() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        OperationReport cut = post(p, DAY, "1", line(cut(order), p.an(), "80"));
        OperationReport assembled = post(p, DAY, "2", line(assemble(order), p.an(), "50"));
        StockMove receipt = receive(p, order, "50");

        OperationReport undoCut = reversal(p, cut, DAY);
        assertThatThrownBy(() -> approve(p, undoCut))
                .as("lắp đã dùng 50")
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.REPORT_NOT_REVERSIBLE));
        OperationReport undoAssembled = reversal(p, assembled, DAY);
        assertThatThrownBy(() -> approve(p, undoAssembled))
                .as("đã nhập kho 50")
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.REPORT_NOT_REVERSIBLE));
        assertThatThrownBy(() -> reversal(p, cut, DAY))
                .as("đã có phiếu đảo")
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.REPORT_NOT_REVERSIBLE));

        StockMove undoReceipt = as(
                p,
                p.foreman(),
                () -> moves.submit(
                        moves.reverse(receipt.requireId(), DAY, "Nhập nhầm").requireId(), null),
                FOREMAN);
        approveMove(p, undoReceipt);
        retire(p, p.an());
        approve(p, undoAssembled);
        OperationReport undone = approve(p, undoCut);
        assertThat(good(p, order))
                .as("người làm đã nghỉ vẫn đảo được phiếu của họ")
                .containsExactly("0", "0");
        assertThatThrownBy(() -> reversal(p, undone, DAY))
                .as("không đảo phiếu đảo")
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.REPORT_NOT_REVERSIBLE));
        assertNoIntegrityIssue(p);
    }

    @Test
    void approvingAReversalNeedsStepUpAndTheReversalCannotBeEdited() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        OperationReport posted = post(p, DAY, "1", line(cut(order), p.an(), "80"));
        assertThatThrownBy(() ->
                        as(p, p.foreman(), () -> reports.reverse(posted.requireId(), DAY.minusDays(1), null), FOREMAN))
                .satisfies(e -> assertCode(e, CommonErrorCode.VALIDATION));
        OperationReport draft = as(p, p.foreman(), () -> reports.reverse(posted.requireId(), null, null), FOREMAN);
        assertThatThrownBy(() -> as(
                        p,
                        p.foreman(),
                        () -> reports.update(
                                draft.requireId(), version(draft), content(p, DAY, "1", line(cut(order), p.an(), "1"))),
                        FOREMAN))
                .satisfies(e -> assertCode(e, DocumentErrorCode.DOCUMENT_INVALID_STATE));
        String uri = "/api/operation-reports/" + draft.requireId();
        Reply submitted = call(p, p.foreman(), postJson(uri + "/submit", "{}"), FOREMAN);
        Reply withoutMfa = reply(approval(uri, submitted)
                .with(authentication(TestPrincipals.userWithoutMfa(p.tenant(), p.director(), DIRECTOR))));
        assertThat(withoutMfa.status()).isEqualTo(401);
        assertThat(withoutMfa.text("code")).isEqualTo("MEP-PLT-MFA-REQUIRED");
        assertThat(call(p, p.director(), approval(uri, submitted), DIRECTOR).text("status"))
                .isEqualTo("POSTED");
        assertThat(good(p, order)).containsExactly("0", "0");
    }

    // ---- đóng lệnh, số theo tháng ----

    @Test
    void anOrderClosesOnlyAfterItsReportsAndThenRefusesThem() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        LocalDate later = DAY.plusDays(3);
        OperationReport waiting = submit(p, later, "1", line(cut(order), p.an(), "10"));
        assertThatThrownBy(() -> close(p, order, later))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.ORDER_HAS_OPEN_REPORTS));
        OperationReport posted = approve(p, waiting);
        assertThatThrownBy(() -> close(p, order, later.minusDays(1)))
                .as("đóng trước ngày phiếu báo")
                .satisfies(e -> assertCode(e, CommonErrorCode.VALIDATION));
        close(p, order, later);
        assertThatThrownBy(() -> create(p, later, "2", line(cut(order), p.an(), "1")))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.ORDER_NOT_OPEN));
        assertThatThrownBy(() -> reversal(p, posted, later))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.ORDER_NOT_OPEN));
    }

    @Test
    void activityCountsAReversalInItsOwnMonth() {
        Plant p = plant();
        ProductionOrder order = openOrder(p, "100");
        LocalDate july = LocalDate.of(2026, 7, 10);
        post(p, DAY, "1", new LineInput(cut(order), p.an(), dec("5"), dec("8"), dec("80"), dec("3")));
        OperationReport assembled =
                post(p, DAY, "2", new LineInput(assemble(order), p.binh(), dec("0"), dec("4"), dec("50"), dec("0")));
        approve(p, reversal(p, assembled, july));
        post(p, july, "1", new LineInput(assemble(order), p.binh(), dec("0"), dec("6"), dec("70"), dec("2")));
        receive(p, order, "20");
        close(p, order, july);
        ProductionOrder untouched = openOrder(p, "5");

        ProductionActivity june = activity(p, YearMonth.of(2026, 6), order);
        assertThat(june.closed()).isFalse();
        assertThat(june.machineHours()).isEqualByComparingTo("5");
        assertThat(june.laborHours()).isEqualByComparingTo("12");
        assertThat(june.pieceworkAmount()).as("80 × 10.000 + 50 × 15.000").isEqualByComparingTo("1550000");
        assertThat(june.operations())
                .extracting(op -> plain(op.goodToDate()) + "/" + plain(op.rejectedToDate()))
                .containsExactly("80/3", "50/0");
        assertThat(june.receivedInMonth()).isEqualByComparingTo("20");

        assertThat(inTenant(p, () -> piecework.piecework(YearMonth.of(2026, 6))))
                .as("cho bảng lương: theo người, phân xưởng, lệnh")
                .extracting(total -> total.employeeId() + " " + total.orgUnitId() + " " + total.productionOrderId()
                        + " " + plain(total.amount()) + " " + plain(total.laborHours()))
                .containsExactlyInAnyOrder(
                        p.an() + " " + p.workshop() + " " + order.requireId() + " 800000 8",
                        p.binh() + " " + p.workshop() + " " + order.requireId() + " 750000 4");
        assertThat(inTenant(p, () -> piecework.piecework(YearMonth.of(2026, 7))))
                .singleElement()
                .satisfies(total -> {
                    assertThat(total.amount()).as("phiếu đảo trừ vào tháng đảo").isEqualByComparingTo("300000");
                    assertThat(total.laborHours()).isEqualByComparingTo("2");
                });

        ProductionActivity next = activity(p, YearMonth.of(2026, 7), order);
        assertThat(next.closed()).isTrue();
        assertThat(next.machineHours()).isZero();
        assertThat(next.laborHours()).as("6 − 4 của phiếu đảo").isEqualByComparingTo("2");
        assertThat(next.pieceworkAmount()).as("(70 − 50) × 15.000").isEqualByComparingTo("300000");
        assertThat(next.operations())
                .extracting(op -> plain(op.goodToDate()) + "/" + plain(op.rejectedToDate()))
                .containsExactly("80/3", "70/2");
        assertThat(next.receivedInMonth()).isZero();
        assertThat(next.receivedToDate()).isEqualByComparingTo("20");
        assertThat(next.rejectedToDate()).isZero();

        assertThat(inTenant(p, () -> manufacturing.activity(YearMonth.of(2026, 8))))
                .as("lệnh đóng tháng 7 không còn ở tháng 8")
                .singleElement()
                .satisfies(only -> {
                    assertThat(only.order().id()).isEqualTo(untouched.requireId());
                    assertThat(only.pieceworkAmount()).isZero();
                });
        assertThat(inTenant(p, () -> manufacturing.activity(YearMonth.of(2026, 5))))
                .as("trước ngày lệnh")
                .isEmpty();
        assertThat(inTenant(p, () -> manufacturing.orders(Set.of(order.requireId(), UUID.randomUUID()))))
                .singleElement()
                .satisfies(info -> {
                    assertThat(info.routed()).isTrue();
                    assertThat(info.closedOn()).isEqualTo(july);
                });
    }

    private ProductionActivity activity(Plant p, YearMonth month, ProductionOrder order) {
        return inTenant(p, () -> manufacturing.activity(month)).stream()
                .filter(activity -> activity.order().id().equals(order.requireId()))
                .findFirst()
                .orElseThrow();
    }

    // ---- dựng dữ liệu ----

    private Plant plant() {
        UUID tenant = TenantFixtures.newTenant();
        UUID root = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        return AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    UUID factory = orgUnits.create("NM", "Nhà máy", OrgUnitType.FACTORY, root, null, null, null)
                            .requireId();
                    UUID workshop = orgUnits.create(
                                    "PX1", "Phân xưởng 1", OrgUnitType.WORKSHOP, factory, null, null, null)
                            .requireId();
                    UUID other = orgUnits.create("PX2", "Phân xưởng 2", OrgUnitType.WORKSHOP, factory, null, null, null)
                            .requireId();
                    UUID piece = uoms.create("CAI", "Cái", 0).requireId();
                    UUID wood = item("GO", ItemType.RAW_MATERIAL, piece);
                    UUID chair = item("G", ItemType.FINISHED_GOOD, piece);
                    UUID warehouse = warehouses
                            .create("K", "Kho", WarehouseType.STANDARD, factory, null)
                            .requireId();
                    Bom bom = boms.create(
                            chair,
                            new BomService.Content(
                                    LocalDate.of(2026, 1, 1),
                                    BigDecimal.ONE,
                                    List.of(new BomService.LineInput(
                                            BomLineKind.MATERIAL, wood, piece, dec("4"), null, null))));
                    boms.activate(bom.requireId(), Objects.requireNonNull(bom.getVersion()));
                    UUID center = workCenters.create("MAY", "Máy", workshop).requireId();
                    Routing routing = routings.create(
                            chair,
                            new RoutingService.Content(
                                    LocalDate.of(2026, 1, 1),
                                    List.of(
                                            new RoutingService.OperationInput("Cắt", center, null, null, dec("10000")),
                                            new RoutingService.OperationInput(
                                                    "Lắp", center, null, null, dec("15000")))));
                    routings.activate(routing.requireId(), Objects.requireNonNull(routing.getVersion()));
                    plannedCosts.create(chair, LocalDate.of(2026, 1, 1), dec("100000"));
                    UUID retired =
                            employees.create("NV3", "Người đã nghỉ", workshop).requireId();
                    employees.update(retired, 0, "Người đã nghỉ", workshop, EmployeeStatus.INACTIVE, Employment.NONE);
                    return new Plant(
                            tenant,
                            workshop,
                            other,
                            chair,
                            warehouse,
                            employees.create("NV1", "Nguyễn An", workshop).requireId(),
                            employees.create("NV2", "Trần Bình", workshop).requireId(),
                            retired,
                            UUID.randomUUID(),
                            UUID.randomUUID());
                },
                SETUP);
    }

    private UUID item(String code, ItemType type, UUID uom) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, ItemTracking.NONE, false, null)
                .requireId();
    }

    private void retire(Plant p, UUID employeeId) {
        AsTenantUser.run(
                p.tenant(),
                () -> {
                    Employee employee = employees.get(employeeId);
                    employees.update(
                            employeeId,
                            Objects.requireNonNull(employee.getVersion()),
                            employee.getFullName(),
                            employee.getOrgUnitId(),
                            EmployeeStatus.INACTIVE,
                            Employment.NONE);
                },
                "hr.employee:read",
                "hr.employee:update");
    }

    private static ProductionOrderService.OrderContent orderContent(Plant p, String quantity) {
        return new ProductionOrderService.OrderContent(
                p.workshop(),
                DAY,
                p.chair(),
                dec(quantity),
                p.warehouse(),
                p.warehouse(),
                DAY,
                LocalDate.of(2026, 7, 31),
                "Lệnh thử",
                null,
                null);
    }

    private ProductionOrder openOrder(Plant p, String quantity) {
        ProductionOrder submitted = as(
                p,
                p.foreman(),
                () -> orders.submit(orders.create(orderContent(p, quantity)).requireId(), null),
                FOREMAN);
        return as(
                        p,
                        p.director(),
                        () -> orders.approve(
                                submitted.requireId(), Objects.requireNonNull(submitted.getVersion()), null, null),
                        DIRECTOR)
                .order();
    }

    private void close(Plant p, ProductionOrder order, LocalDate on) {
        as(
                p,
                p.foreman(),
                () -> {
                    long version =
                            Objects.requireNonNull(orders.get(order.requireId()).getVersion());
                    return orders.close(order.requireId(), version, on, "Ngừng làm mẫu này");
                },
                FOREMAN);
    }

    private static UUID cut(ProductionOrder order) {
        return order.sortedOperations().getFirst().requireId();
    }

    private static UUID assemble(ProductionOrder order) {
        return order.sortedOperations().getLast().requireId();
    }

    // ---- phiếu báo ----

    private static LineInput line(UUID operation, UUID employee, String good) {
        return new LineInput(operation, employee, dec("0"), dec("0"), dec(good), dec("0"));
    }

    private static OperationReportService.ReportContent content(
            Plant p, LocalDate date, String shift, LineInput... lines) {
        return new OperationReportService.ReportContent(p.workshop(), date, shift, null, List.of(lines));
    }

    private OperationReport create(Plant p, LocalDate date, String shift, LineInput... lines) {
        return as(p, p.foreman(), () -> reports.create(content(p, date, shift, lines)), FOREMAN);
    }

    private OperationReport submit(Plant p, LocalDate date, String shift, LineInput... lines) {
        OperationReport draft = create(p, date, shift, lines);
        return as(p, p.foreman(), () -> reports.submit(draft.requireId(), null), FOREMAN);
    }

    private OperationReport approve(Plant p, OperationReport report) {
        OperationReport posted =
                as(p, p.director(), () -> reports.approve(report.requireId(), version(report), null, null), DIRECTOR);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    private OperationReport post(Plant p, LocalDate date, String shift, LineInput... lines) {
        return approve(p, submit(p, date, shift, lines));
    }

    private OperationReport reversal(Plant p, OperationReport original, LocalDate date) {
        return as(
                p,
                p.foreman(),
                () -> reports.submit(
                        reports.reverse(original.requireId(), date, "Báo nhầm").requireId(), null),
                FOREMAN);
    }

    private void assertInvalid(Plant p, UUID workshop, LocalDate date, LineInput... lines) {
        assertThatThrownBy(() -> as(
                        p,
                        p.foreman(),
                        () -> reports.create(
                                new OperationReportService.ReportContent(workshop, date, "1", null, List.of(lines))),
                        FOREMAN))
                .satisfies(e -> assertCode(e, ManufacturingErrorCode.REPORT_INVALID));
    }

    // ---- nhập kho ----

    private StockMove receive(Plant p, ProductionOrder order, String quantity) {
        StockMoveService.LineInput line = new StockMoveService.LineInput(
                order.requireId(), null, null, dec(quantity), null, null, null, null, null, null, null, null, null);
        StockMove submitted = as(
                p,
                p.foreman(),
                () -> moves.submit(
                        moves.createFromSource(new StockMoveService.SourceInput(
                                        ProductionOrder.DOCUMENT_TYPE,
                                        order.requireId(),
                                        MoveType.PRODUCTION_RECEIPT,
                                        DAY,
                                        null,
                                        List.of(line)))
                                .requireId(),
                        null),
                FOREMAN);
        return approveMove(p, submitted);
    }

    private StockMove approveMove(Plant p, StockMove move) {
        StockMove posted = as(
                p,
                p.director(),
                () -> moves.approve(move.requireId(), Objects.requireNonNull(move.getVersion()), null, null),
                DIRECTOR);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    // ---- đọc kết quả ----

    /** Số đạt lũy kế của từng công đoạn theo thứ tự làm. */
    private List<String> good(Plant p, ProductionOrder order) {
        return as(p, p.foreman(), () -> orders.progress(order.requireId()), FOREMAN).operations().values().stream()
                .map(operation -> plain(operation.good()))
                .toList();
    }

    /** Băm lại chứng từ đã ghi sổ: nội dung phải ổn định qua lần nạp lại (ADR 0044). */
    private void assertNoIntegrityIssue(Plant p) {
        integrityJob.run();
        assertThat(inTenant(
                        p,
                        () -> jdbc.sql("select count(*) from plt.document_integrity_issue")
                                .query(Long.class)
                                .single()))
                .isZero();
    }

    private static long version(OperationReport report) {
        return Objects.requireNonNull(report.getVersion());
    }

    private static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }

    private static String plain(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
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

    private static String jsonLine(UUID operation, UUID employee, String numbers) {
        return "{\"operationId\":\"" + operation + "\",\"employeeId\":\"" + employee + "\"," + numbers + "}";
    }

    private static MockHttpServletRequestBuilder approval(String uri, Reply seen) {
        return postJson(uri + "/approve", "{}").header("If-Match", Objects.requireNonNull(seen.etag()));
    }

    private Reply call(Plant p, UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        return reply(request.with(authentication(TestPrincipals.user(p.tenant(), user, permissions))));
    }

    private Reply reply(MockHttpServletRequestBuilder request) {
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
