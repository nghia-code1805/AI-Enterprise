package vn.mep.inventory.internal.movement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.inventory.InventoryApi;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.inventory.internal.stock.CostingMethod;
import vn.mep.inventory.internal.stock.CostingPolicyService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.item.Item;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.TestStockMoveSources;

/**
 * Kho lõi (GĐ 2 lát 1, ADR 0046, thiết kế GĐ 2 mục 4) trên PostgreSQL thật: ba loại phiếu kho trên một khung chứng từ (số
 * {@code PNK-}, {@code PXK-}, {@code PCK-} riêng), giá bình quân di động và FIFO tính tay, tồn không âm khi xuất đồng thời,
 * serial tồn tối đa 1, giữ hàng đồng thời không vượt số có thể bán, đảo phiếu nhập khi hàng đã xuất bị chặn, phạm vi đơn vị của
 * thủ kho, ẩn giá trị khi thiếu quyền giá vốn, hạch toán INV-TRF và hàng gửi bán, nguồn thử bằng
 * {@link TestStockMoveSources}.
 */
@MepWorkerIntegrationTest
class StockMoveIT {

    private static final Instant NOW = Instant.parse("2026-06-15T03:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);

    private static final String[] KEEPER = {
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update",
        "inventory.stock-balance:read",
        "inventory.cost:read"
    };
    private static final String[] APPROVER = {
        "inventory.stock-move:read", "inventory.stock-move:approve", "inventory.cost:read"
    };
    private static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.item:read",
        "masterdata.item:update",
        "masterdata.warehouse:create",
        "masterdata.warehouse:update",
        "accounting.period:create",
        "inventory.costing-policy:read",
        "inventory.costing-policy:update"
    };

    @Autowired
    StockMoveService moves;

    @Autowired
    CostingPolicyService policies;

    @Autowired
    InventoryApi inventory;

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
    TestStockMoveSources.Receipt receiptSource;

    @Autowired
    TestStockMoveSources.Issue issueSource;

    @Autowired
    OutboxProcessor processor;

    @Autowired
    DocumentIntegrityJob integrityJob;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    /** Một doanh nghiệp: hai đơn vị, bốn kho (hai thường ở đơn vị A, một thường ở đơn vị B, một gửi bán ở A), bốn mặt hàng. */
    private record Company(
            UUID tenant,
            UUID orgA,
            UUID orgB,
            UUID uom,
            UUID raw,
            UUID goods,
            UUID lotItem,
            UUID serialItem,
            UUID whA,
            UUID whA2,
            UUID whB,
            UUID consignment,
            UUID keeper,
            UUID approver) {}

    @BeforeEach
    void setUp() {
        clock.setInstant(NOW);
    }

    @Test
    void movingAverageIssuesMatchTheHandCalculationAndIssuingEverythingBringsTheValueToZero() {
        Company c = company("MA");
        StockMove first = post(c, opening(c, c.whA(), line(c.raw(), "10", "1000")));
        StockMove second = post(c, opening(c, c.whA(), line(c.raw(), "5", "1300")));
        assertThat(first.getDocNo()).isEqualTo("PNK-2026-000001");
        assertThat(second.getDocNo()).isEqualTo("PNK-2026-000002");
        assertBalance(c, c.raw(), c.whA(), "15", "16500");

        // 16.500 / 15 = 1.100 một đơn vị: xuất 4 là 4.400.
        StockMove issue = post(c, fromIssueSource(c, c.whA(), sourceLine(c.raw(), "4")));
        assertThat(issue.getDocNo()).isEqualTo("PXK-2026-000001");
        assertThat(issue.sortedLines().get(0).getAmount()).isEqualByComparingTo("4400");
        assertBalance(c, c.raw(), c.whA(), "11", "12100");

        StockMove rest = post(c, fromIssueSource(c, c.whA(), sourceLine(c.raw(), "11")));
        assertThat(rest.sortedLines().get(0).getAmount()).isEqualByComparingTo("12100");
        assertBalance(c, c.raw(), c.whA(), "0", "0");

        assertThat(issueSource.callbacksOf(rest.requireId()))
                .singleElement()
                .satisfies(
                        callback -> assertThat(callback.lines().get(0).amount()).isEqualByComparingTo("12100"));
    }

    @Test
    void fifoTakesTheOldestLayersFirstAcrossSeveralLayers() {
        Company c = company("FI");
        long version = as(c, c.keeper(), () -> policies.current().version(), MASTER);
        as(c, c.keeper(), () -> policies.change(version, CostingMethod.FIFO), MASTER);
        post(c, opening(c, c.whA(), line(c.raw(), "10", "1000")));
        post(c, opening(c, c.whA(), line(c.raw(), "5", "1300")));

        // 10 × 1.000 + 2 × 1.300 = 12.600; còn 3 × 1.300 = 3.900.
        StockMove issue = post(c, fromIssueSource(c, c.whA(), sourceLine(c.raw(), "12")));
        assertThat(issue.sortedLines().get(0).getAmount()).isEqualByComparingTo("12600");
        assertBalance(c, c.raw(), c.whA(), "3", "3900");
        StockMove rest = post(c, fromIssueSource(c, c.whA(), sourceLine(c.raw(), "3")));
        assertThat(rest.sortedLines().get(0).getAmount()).isEqualByComparingTo("3900");
        assertBalance(c, c.raw(), c.whA(), "0", "0");

        long after = as(c, c.keeper(), () -> policies.current().version(), MASTER);
        assertThatThrownBy(() -> as(c, c.keeper(), () -> policies.change(after, CostingMethod.MOVING_AVERAGE), MASTER))
                .as("năm đã có phiếu ghi sổ thì không đổi phương pháp")
                .satisfies(e -> assertCode(e, InventoryErrorCode.COSTING_POLICY_LOCKED));
    }

    @Test
    void twoConcurrentIssuesNeverDriveStockNegative() {
        Company c = company("CC");
        post(c, opening(c, c.whA(), line(c.raw(), "10", "1000")));
        UUID first = submitted(c, fromIssueSource(c, c.whA(), sourceLine(c.raw(), "7")));
        UUID second = submitted(c, fromIssueSource(c, c.whA(), sourceLine(c.raw(), "7")));
        List<UUID> ids = List.of(first, second);
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();

        List<Concurrency.Outcome<DocumentStatus>> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            UUID id = ids.get(next.getAndIncrement());
            return as(c, c.approver(), () -> moves.approve(id, 1, null, null).getStatus(), APPROVER);
        });

        assertThat(outcomes.stream().filter(Concurrency.Outcome::isSuccess)).hasSize(1);
        assertThat(outcomes.stream().filter(o -> !o.isSuccess()))
                .singleElement()
                .satisfies(o -> assertCode(Objects.requireNonNull(o.error()), InventoryErrorCode.INSUFFICIENT_STOCK));
        assertBalance(c, c.raw(), c.whA(), "3", "3000");
    }

    @Test
    void aSerialIsNeverInStockTwiceAndSerialLinesCarryOne() {
        Company c = company("SR");
        post(
                c,
                opening(
                        c,
                        c.whA(),
                        new StockMoveService.LineInput(
                                null,
                                c.serialItem(),
                                c.uom(),
                                new BigDecimal("1"),
                                new BigDecimal("500000"),
                                null,
                                null,
                                "SN-001",
                                null,
                                null)));
        UUID again = submitted(
                c,
                opening(
                        c,
                        c.whA2(),
                        new StockMoveService.LineInput(
                                null,
                                c.serialItem(),
                                c.uom(),
                                new BigDecimal("1"),
                                new BigDecimal("500000"),
                                null,
                                null,
                                "SN-001",
                                null,
                                null)));
        assertThatThrownBy(() -> as(c, c.approver(), () -> moves.approve(again, 1, null, null), APPROVER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.LOT_INVALID));

        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> moves.create(opening(
                                c,
                                c.whA(),
                                new StockMoveService.LineInput(
                                        null,
                                        c.serialItem(),
                                        c.uom(),
                                        new BigDecimal("2"),
                                        new BigDecimal("1"),
                                        null,
                                        null,
                                        "SN-002",
                                        null,
                                        null))),
                        KEEPER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_MOVE_INVALID));
        assertThat(inTenant(
                        c,
                        () -> jdbc.sql("select max(quantity) from inv.stock_location_balance where serial")
                                .query(BigDecimal.class)
                                .single()))
                .isEqualByComparingTo("1");
    }

    @Test
    void concurrentReservationsNeverExceedWhatIsAvailable() {
        Company c = company("RS");
        post(c, opening(c, c.whA(), line(c.raw(), "10", "1000")));
        List<Concurrency.Outcome<BigDecimal>> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            UUID doc = UUID.randomUUID();
            return as(
                    c,
                    c.keeper(),
                    () -> tx.execute(status -> inventory
                            .reserve(
                                    "TST_ORDER",
                                    doc,
                                    List.of(new InventoryApi.ReserveLine(
                                            UUID.randomUUID(), c.raw(), c.whA(), new BigDecimal("7"))))
                            .get(0)
                            .quantity()),
                    KEEPER);
        });

        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        BigDecimal held =
                outcomes.stream().map(o -> Objects.requireNonNull(o.value())).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(held).as("7 + 3: người sau chỉ giữ được phần còn lại").isEqualByComparingTo("10");
        BigDecimal atp = as(c, c.keeper(), () -> tx.execute(s -> inventory.atp(c.raw(), c.whA())), KEEPER);
        assertThat(atp).isEqualByComparingTo("0");
        UUID issue = submitted(c, fromIssueSource(c, c.whA(), sourceLine(c.raw(), "1")));
        assertThatThrownBy(() -> as(c, c.approver(), () -> moves.approve(issue, 1, null, null), APPROVER))
                .as("hàng đang giữ cho chứng từ khác không xuất được")
                .satisfies(e -> assertCode(e, InventoryErrorCode.INSUFFICIENT_STOCK));
    }

    @Test
    void reversingAReceiptWhoseGoodsWereIssuedIsBlockedWhileReversingTheIssueRestoresIt() {
        Company c = company("RV");
        StockMove receipt = post(c, opening(c, c.whA(), line(c.raw(), "10", "1000")));
        StockMove issue = post(c, fromIssueSource(c, c.whA(), sourceLine(c.raw(), "6")));

        StockMove receiptReversal = as(c, c.keeper(), () -> moves.reverse(receipt.requireId(), null, null), KEEPER);
        assertThat(receiptReversal.isReversal()).isTrue();
        as(c, c.keeper(), () -> moves.submit(receiptReversal.requireId(), null), KEEPER);
        assertThatThrownBy(() ->
                        as(c, c.approver(), () -> moves.approve(receiptReversal.requireId(), 1, null, null), APPROVER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.REVERSAL_NOT_POSSIBLE));
        assertThatThrownBy(() -> as(c, c.keeper(), () -> moves.reverse(receipt.requireId(), null, null), KEEPER))
                .as("một phiếu một phiếu đảo")
                .satisfies(e -> assertCode(e, InventoryErrorCode.ALREADY_REVERSED));

        StockMove issueReversal = as(c, c.keeper(), () -> moves.reverse(issue.requireId(), null, null), KEEPER);
        as(c, c.keeper(), () -> moves.submit(issueReversal.requireId(), null), KEEPER);
        StockMove done = as(c, c.approver(), () -> moves.approve(issueReversal.requireId(), 1, null, null), APPROVER);
        assertThat(done.getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertThat(issueSource.callbacksOf(done.requireId()))
                .singleElement()
                .satisfies(callback -> assertThat(callback.reversal()).isTrue());
        assertBalance(c, c.raw(), c.whA(), "10", "10000");

        StockMove retry =
                as(c, c.approver(), () -> moves.approve(receiptReversal.requireId(), 1, null, null), APPROVER);
        assertThat(retry.getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertBalance(c, c.raw(), c.whA(), "0", "0");
    }

    @Test
    void theMakerCannotApproveAndOnlyManualOpeningAndTransferMovesExist() {
        Company c = company("SA");
        UUID id = submitted(c, opening(c, c.whA(), line(c.raw(), "1", "1")));
        assertThatThrownBy(() -> as(c, c.keeper(), () -> moves.approve(id, 1, null, null), APPROVER))
                .satisfies(e -> assertCode(e, DocumentErrorCode.SELF_APPROVAL));
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> moves.create(new StockMoveService.ManualInput(
                                MoveType.SALES, DAY, c.whA(), null, null, List.of(line(c.raw(), "1", null)))),
                        KEEPER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_MOVE_INVALID));
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> moves.create(opening(c, c.consignment(), line(c.raw(), "1", "1"))),
                        KEEPER))
                .as("hàng vào kho gửi bán chỉ qua phiếu chuyển kho")
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_MOVE_INVALID));
    }

    @Test
    void aReceiptFromASourceTakesItsCostFromTheSourceAndTheSourceCanRefuse() {
        Company c = company("SC");
        UUID order = UUID.randomUUID();
        UUID orderLine = UUID.randomUUID();
        receiptSource.register(
                order,
                new SourceDraft(
                        c.whA(),
                        null,
                        null,
                        List.of(new SourceDraft.Line(
                                orderLine, c.goods(), c.uom(), new BigDecimal("8"), new BigDecimal("2500")))));
        StockMove draft = as(
                c,
                c.keeper(),
                () -> moves.createFromSource(
                        new StockMoveService.SourceInput(TestStockMoveSources.RECEIPT_TYPE, order, DAY, null, null)),
                KEEPER);
        assertThat(draft.getMoveType()).isEqualTo(MoveType.PURCHASE);
        assertThat(draft.sortedLines().get(0).getAmount()).isEqualByComparingTo("20000");

        receiptSource.reject(order, true);
        assertThatThrownBy(() -> as(c, c.keeper(), () -> moves.submit(draft.requireId(), null), KEEPER))
                .satisfies(e -> assertCode(e, CommonErrorCode.VALIDATION));
        receiptSource.reject(order, false);
        as(c, c.keeper(), () -> moves.submit(draft.requireId(), null), KEEPER);
        as(c, c.approver(), () -> moves.approve(draft.requireId(), 1, null, null), APPROVER);
        assertThat(receiptSource.callbacksOf(draft.requireId())).hasSize(1);
        assertBalance(c, c.goods(), c.whA(), "8", "20000");

        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> moves.createFromSource(new StockMoveService.SourceInput(
                                TestStockMoveSources.RECEIPT_TYPE,
                                order,
                                DAY,
                                null,
                                List.of(new StockMoveService.LineInput(
                                        orderLine,
                                        null,
                                        null,
                                        new BigDecimal("9"),
                                        null,
                                        null,
                                        null,
                                        null,
                                        null,
                                        null)))),
                        KEEPER))
                .as("không vượt phần còn lại của dòng nguồn")
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_MOVE_INVALID));
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> moves.createFromSource(
                                new StockMoveService.SourceInput("NO_SUCH_SOURCE", order, DAY, null, null)),
                        KEEPER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.SOURCE_UNAVAILABLE));
    }

    @Test
    void aStoreKeeperOnlyWorksInWarehousesOfTheirOrgUnit() {
        Company c = company("SP");
        UUID keeper = UUID.randomUUID();
        assertThatThrownBy(() -> AsTenantUser.callWithScopedGrants(
                        c.tenant(),
                        keeper,
                        c.orgA(),
                        () -> moves.create(opening(c, c.whB(), line(c.raw(), "1", "1"))),
                        KEEPER))
                .satisfies(e -> assertCode(e, CommonErrorCode.FORBIDDEN));
        StockMove inScope = AsTenantUser.callWithScopedGrants(
                c.tenant(), keeper, c.orgA(), () -> moves.create(opening(c, c.whA(), line(c.raw(), "1", "1"))), KEEPER);
        assertThat(inScope.getStatus()).isEqualTo(DocumentStatus.DRAFT);
    }

    @Test
    void valuesAreHiddenFromUsersWithoutTheCostPermission() throws Exception {
        Company c = company("HV");
        StockMove receipt = post(c, opening(c, c.whA(), line(c.raw(), "2", "1500")));
        String[] noCost = {"inventory.stock-move:read", "inventory.stock-balance:read"};

        mvc.perform(get("/api/stock-moves/" + receipt.requireId())
                        .with(authentication(TestPrincipals.user(c.tenant(), UUID.randomUUID(), noCost))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].quantity").value("2.0000"))
                .andExpect(jsonPath("$.lines[0].unitCost").doesNotExist())
                .andExpect(jsonPath("$.lines[0].amount").doesNotExist());
        mvc.perform(get("/api/stock-moves/" + receipt.requireId())
                        .with(authentication(TestPrincipals.user(c.tenant(), UUID.randomUUID(), KEEPER))))
                .andExpect(jsonPath("$.lines[0].amount").value("3000"));
        mvc.perform(get("/api/stock-balances?itemId=" + c.raw())
                        .with(authentication(TestPrincipals.user(c.tenant(), UUID.randomUUID(), noCost))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].quantity").value("2.0000"))
                .andExpect(jsonPath("$.items[0].value").doesNotExist());
        mvc.perform(get("/api/stock-balances?itemId=" + c.raw())
                        .with(authentication(TestPrincipals.user(c.tenant(), UUID.randomUUID(), KEEPER))))
                .andExpect(jsonPath("$.items[0].value").value("3000"));
    }

    @Test
    void transfersBetweenOrgUnitsAndThroughConsignmentPostTheRightAccounts() {
        Company c = company("TR");
        post(c, opening(c, c.whA(), line(c.raw(), "10", "1000"), line(c.goods(), "4", "5000")));

        StockMove sameUnit = post(c, transfer(c, c.whA(), c.whA2(), line(c.raw(), "1", null)));
        StockMove betweenUnits = post(c, transfer(c, c.whA(), c.whB(), line(c.raw(), "2", null)));
        StockMove toConsignment = post(c, transfer(c, c.whA(), c.consignment(), line(c.goods(), "3", null)));
        StockMove back = post(c, transfer(c, c.consignment(), c.whA(), line(c.goods(), "1", null)));
        assertThat(betweenUnits.getDocNo()).startsWith("PCK-2026-");
        assertThat(betweenUnits.sortedLines().get(0).getAmount()).isEqualByComparingTo("2000");
        assertBalance(c, c.raw(), c.whB(), "2", "2000");
        assertBalance(c, c.goods(), c.consignment(), "2", "10000");

        processor.processBatch();

        assertThat(entryLines(c, sameUnit.requireId()))
                .as("cùng đơn vị, hai kho thường: không bút toán")
                .isEmpty();
        assertThat(entryLines(c, betweenUnits.requireId()))
                .extracting(row -> row.get("system_code"), row -> row.get("org_unit_id"), StockMoveIT::signed)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("152", c.orgB(), new BigDecimal("2000")),
                        org.assertj.core.groups.Tuple.tuple("152", c.orgA(), new BigDecimal("-2000")));
        assertThat(entryLines(c, toConsignment.requireId()))
                .extracting(row -> row.get("system_code"), StockMoveIT::signed)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("157", new BigDecimal("15000")),
                        org.assertj.core.groups.Tuple.tuple("156", new BigDecimal("-15000")));
        assertThat(entryLines(c, back.requireId()))
                .extracting(row -> row.get("system_code"), StockMoveIT::signed)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("156", new BigDecimal("5000")),
                        org.assertj.core.groups.Tuple.tuple("157", new BigDecimal("-5000")));
        assertThat(inTenant(
                        c,
                        () -> jdbc.sql("select count(*) from acc.posting_event where status <> 'POSTED'")
                                .query(Long.class)
                                .single()))
                .isZero();

        // Đảo phiếu gửi bán: hàng đi ngược nên thành INV-CSG-IN.
        StockMove reversal = as(c, c.keeper(), () -> moves.reverse(toConsignment.requireId(), null, null), KEEPER);
        as(c, c.keeper(), () -> moves.submit(reversal.requireId(), null), KEEPER);
        assertThatThrownBy(
                        () -> as(c, c.approver(), () -> moves.approve(reversal.requireId(), 1, null, null), APPROVER))
                .as("hàng gửi bán đã về một phần: không hoàn đủ 3 được")
                .satisfies(e -> assertCode(e, InventoryErrorCode.REVERSAL_NOT_POSSIBLE));
    }

    @Test
    void stockMovesAreIsolatedPerTenantStayIntactAndBlockDeactivatingItemsInStock() {
        Company c = company("IS");
        StockMove receipt = post(c, opening(c, c.whA(), line(c.raw(), "3", "100")));

        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "select count(*) from inv.stock_move where id = '" + receipt.requireId() + "'"))
                .isZero();
        assertThat(AsTenantUser.count(
                        MepPostgres.APP,
                        TenantFixtures.TENANT_B,
                        "select count(*) from inv.stock_balance where item_id = '" + c.raw() + "'"))
                .isZero();
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        c.tenant(),
                        "update inv.stock_move_line set quantity = 1 where stock_move_id = '" + receipt.requireId()
                                + "'"))
                .isEqualTo("MEP02");
        assertThat(AsTenantUser.sqlState(
                        MepPostgres.APP,
                        c.tenant(),
                        "delete from inv.stock_move where id = '" + receipt.requireId() + "'"))
                .isNotEqualTo("OK");

        Item item = as(c, c.keeper(), () -> items.get(c.raw()), MASTER);
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> items.update(
                                c.raw(),
                                Objects.requireNonNull(item.getVersion()),
                                item.getName(),
                                item.getAccountingGroup(),
                                null,
                                MasterStatus.INACTIVE),
                        MASTER))
                .satisfies(e -> assertCode(e, MasterDataErrorCode.IN_USE));

        integrityJob.run();
        assertThat(inTenant(
                        c,
                        () -> jdbc.sql("select count(*) from plt.document_integrity_issue"
                                        + " where document_type like 'STOCK_%'")
                                .query(Long.class)
                                .single()))
                .as("nội dung băm của phiếu kho ổn định qua lần nạp lại")
                .isZero();
    }

    // ---- hỗ trợ ----

    private Company company(String code) {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgA = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID orgB = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID admin = UUID.randomUUID();
        return AsTenantUser.callAsUser(
                tenant,
                admin,
                () -> {
                    periods.openYear(2026);
                    UUID uom = uoms.create(code + "-CAI", "Cái", 0).requireId();
                    UUID raw = item(code + "-NVL", ItemType.RAW_MATERIAL, uom, ItemTracking.NONE);
                    UUID goods = item(code + "-HH", ItemType.MERCHANDISE, uom, ItemTracking.NONE);
                    UUID lot = item(code + "-LO", ItemType.RAW_MATERIAL, uom, ItemTracking.LOT);
                    UUID serial = item(code + "-SN", ItemType.MERCHANDISE, uom, ItemTracking.SERIAL);
                    UUID whA = warehouses
                            .create(code + "-KA", "Kho A", WarehouseType.STANDARD, orgA, null)
                            .requireId();
                    UUID whA2 = warehouses
                            .create(code + "-KA2", "Kho A2", WarehouseType.STANDARD, orgA, null)
                            .requireId();
                    UUID whB = warehouses
                            .create(code + "-KB", "Kho B", WarehouseType.STANDARD, orgB, null)
                            .requireId();
                    UUID consignment = warehouses
                            .create(code + "-KGB", "Kho gửi bán", WarehouseType.CONSIGNMENT, orgA, null)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    return new Company(
                            tenant,
                            orgA,
                            orgB,
                            uom,
                            raw,
                            goods,
                            lot,
                            serial,
                            whA,
                            whA2,
                            whB,
                            consignment,
                            UUID.randomUUID(),
                            UUID.randomUUID());
                },
                MASTER);
    }

    private UUID item(String code, ItemType type, UUID uom, ItemTracking tracking) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, tracking, false, null)
                .requireId();
    }

    private static StockMoveService.LineInput line(UUID item, String quantity, @Nullable String unitCost) {
        return new StockMoveService.LineInput(
                null,
                item,
                null,
                new BigDecimal(quantity),
                unitCost == null ? null : new BigDecimal(unitCost),
                null,
                null,
                null,
                null,
                null);
    }

    private static StockMoveService.ManualInput opening(
            Company c, UUID warehouse, StockMoveService.LineInput... lines) {
        return new StockMoveService.ManualInput(MoveType.OPENING, DAY, warehouse, null, null, withUom(c, lines));
    }

    private static StockMoveService.ManualInput transfer(
            Company c, UUID from, UUID to, StockMoveService.LineInput... lines) {
        return new StockMoveService.ManualInput(MoveType.TRANSFER, DAY, from, to, null, withUom(c, lines));
    }

    private static List<StockMoveService.LineInput> withUom(Company c, StockMoveService.LineInput... lines) {
        List<StockMoveService.LineInput> result = new ArrayList<>();
        for (StockMoveService.LineInput line : lines) {
            result.add(new StockMoveService.LineInput(
                    line.sourceLineId(),
                    line.itemId(),
                    line.uomId() == null ? c.uom() : line.uomId(),
                    line.quantity(),
                    line.unitCost(),
                    line.locationId(),
                    line.toLocationId(),
                    line.lotNo(),
                    line.expiryDate(),
                    line.manufacturedOn()));
        }
        return result;
    }

    /** Dòng của chứng từ xuất bán giả. */
    private record SourceLine(UUID item, String quantity) {}

    private static SourceLine sourceLine(UUID item, String quantity) {
        return new SourceLine(item, quantity);
    }

    /** Đăng ký một chứng từ xuất giả và trả bản lập phiếu từ nó. */
    private StockMoveService.SourceInput fromIssueSource(Company c, UUID warehouse, SourceLine... lines) {
        UUID doc = UUID.randomUUID();
        List<SourceDraft.Line> draftLines = new ArrayList<>();
        for (SourceLine line : lines) {
            draftLines.add(new SourceDraft.Line(
                    UUID.randomUUID(), line.item(), c.uom(), new BigDecimal(line.quantity()), null));
        }
        issueSource.register(doc, new SourceDraft(warehouse, null, null, draftLines));
        return new StockMoveService.SourceInput(TestStockMoveSources.ISSUE_TYPE, doc, DAY, null, null);
    }

    /** Lập (tay hoặc từ nguồn), trình bởi thủ kho rồi trả id; phiên bản sau khi trình là 1. */
    private UUID submitted(Company c, Object input) {
        StockMove draft = as(
                c,
                c.keeper(),
                () -> input instanceof StockMoveService.ManualInput manual
                        ? moves.create(manual)
                        : moves.createFromSource((StockMoveService.SourceInput) input),
                KEEPER);
        as(c, c.keeper(), () -> moves.submit(draft.requireId(), null), KEEPER);
        return draft.requireId();
    }

    /** Lập, trình, duyệt (người khác) và trả phiếu đã ghi sổ. */
    private StockMove post(Company c, Object input) {
        UUID id = submitted(c, input);
        StockMove posted = as(c, c.approver(), () -> moves.approve(id, 1, null, null), APPROVER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    private void assertBalance(Company c, UUID item, UUID warehouse, String quantity, String value) {
        Map<String, Object> row = inTenant(
                c,
                () -> jdbc.sql("select quantity, value from inv.stock_balance where item_id = :i and warehouse_id = :w")
                        .param("i", item)
                        .param("w", warehouse)
                        .query()
                        .singleRow());
        assertThat((BigDecimal) row.get("quantity")).isEqualByComparingTo(quantity);
        assertThat((BigDecimal) row.get("value")).isEqualByComparingTo(value);
    }

    private List<Map<String, Object>> entryLines(Company c, UUID move) {
        return inTenant(c, () -> jdbc.sql("""
                        select jl.system_code, jl.org_unit_id, jl.debit, jl.credit
                        from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                        where je.source_doc_type = 'STOCK_TRANSFER' and je.source_doc_id = :m
                        order by jl.line_no
                        """).param("m", move).query().listOfRows());
    }

    /** Nợ dương, Có âm. */
    private static BigDecimal signed(Map<String, Object> row) {
        return ((BigDecimal) row.get("debit"))
                .subtract((BigDecimal) row.get("credit"))
                .stripTrailingZeros()
                .setScale(0);
    }

    private static void assertCode(Throwable thrown, ErrorCode code) {
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private static <T> T as(Company c, UUID user, Supplier<T> action, String... permissions) {
        return AsTenantUser.callAsUser(c.tenant(), user, action, permissions);
    }

    private <T> T inTenant(Company c, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(c.tenant(), () -> tx.execute(status -> action.get())));
    }
}
