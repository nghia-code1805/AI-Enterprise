package vn.mep.inventory.internal.placement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.inventory.InventoryApi;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.inventory.internal.count.StockCount;
import vn.mep.inventory.internal.count.StockCountLine;
import vn.mep.inventory.internal.count.StockCountService;
import vn.mep.inventory.internal.movement.LotDeviation;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.inventory.internal.placement.PutAwayService.PutAwayReason;
import vn.mep.inventory.internal.stock.CostingMethod;
import vn.mep.inventory.internal.stock.CostingPolicyService;
import vn.mep.inventory.internal.stock.LotIssue;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.item.UomConversionService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.Location;
import vn.mep.masterdata.internal.warehouse.LocationService;
import vn.mep.masterdata.internal.warehouse.LocationType;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.approval.ApprovalFlowService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.iam.AccessService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CursorQuery;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.SheetReader;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.TestStockMoveSources;
import vn.mep.testsupport.web.ApiRequests;

/**
 * Chuyển ô, gợi ý lấy và cất hàng, ghi nhận lô khác gợi ý (GĐ 5 lát 5a) trên PostgreSQL thật. Số so sánh là số tính tay ở
 * {@code docs/phases/gd5/data/README.md} mục 11: đỏ thì xem lại phép tính, không sửa số cho khớp chương trình.
 */
@MepWorkerIntegrationTest
class PlacementIT {

    private static final Instant NOW = Instant.parse("2027-01-10T03:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2027, 1, 10);

    private static final String[] KEEPER = {
        "inventory.stock-move:read",
        "inventory.stock-move:create",
        "inventory.stock-move:update",
        "inventory.stock-balance:read",
        "inventory.stock-count:read",
        "inventory.stock-count:create",
        "inventory.bin-transfer:read",
        "inventory.bin-transfer:create",
        "inventory.item-setting:read",
        "inventory.item-setting:update",
        "inventory.cost:read"
    };
    private static final String[] APPROVER = {
        "inventory.stock-move:read",
        "inventory.stock-move:update",
        "inventory.stock-move:approve",
        "inventory.stock-count:read",
        "inventory.stock-count:approve",
        "inventory.cost:read"
    };
    private static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.item:update",
        "masterdata.uom-conversion:create",
        "masterdata.warehouse:create",
        "masterdata.location:create",
        "masterdata.location:read",
        "masterdata.location:update",
        "inventory.costing-policy:read",
        "inventory.costing-policy:update",
        "platform.role:create",
        "platform.user:create",
        "platform.user-role:create",
        "platform.approval-flow:create"
    };

    @Autowired
    BinTransferService transfers;

    @Autowired
    PickSuggestionService picks;

    @Autowired
    PutAwayService putAway;

    @Autowired
    ItemWarehouseSettingService settings;

    @Autowired
    PickingListService pickingLists;

    @Autowired
    StockAlertService alerts;

    @Autowired
    InventoryApi inventory;

    @Autowired
    StockMoveService moves;

    @Autowired
    StockCountService counts;

    @Autowired
    CostingPolicyService policies;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    UomConversionService conversions;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    LocationService locations;

    @Autowired
    ApprovalFlowService flows;

    @Autowired
    AccessService access;

    @Autowired
    List<ImportTarget> importTargets;

    @Autowired
    TestStockMoveSources.Receipt receiptSource;

    @Autowired
    TestStockMoveSources.Issue issueSource;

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

    private record Company(
            UUID tenant,
            UUID orgA,
            UUID orgB,
            UUID box,
            UUID carton,
            UUID milk,
            UUID cloth,
            UUID screw,
            UUID main,
            UUID other,
            Map<String, UUID> bins,
            UUID keeper,
            UUID approver,
            UUID director) {

        UUID bin(String code) {
            return Objects.requireNonNull(bins.get(code), code);
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(NOW);
    }

    @Test
    void suggestionsTakeTheEarliestExpiryThenTheOldestReceiptAlongTheRoute() {
        Company c = stocked("PK");

        assertThat(pick(c, c.cloth(), "50")).containsExactly("B1 B-03 40", "A9 B-04 10");
        PickSuggestionService.Suggestion all = suggest(c, c.milk(), "300");
        assertThat(text(c, all)).containsExactly("L2 A-02 30", "L3 A-01 50", "L3 A-04 20", "L4 B-01 100");
        assertThat(all.demands()).singleElement().satisfies(demand -> {
            assertThat(demand.shortage()).isEqualByComparingTo("100");
            assertThat(demand.expiredQuantity()).isEqualByComparingTo("10");
        });

        UUID first = orderOfCartons(c, "4", "96");
        PickSuggestionService.Suggestion suggestion = suggestFor(c, first);
        assertThat(text(c, suggestion)).containsExactly("L2 A-02 30", "L3 A-01 50", "L3 A-04 16");
        assertThat(suggestion.lines())
                .allSatisfy(line -> assertThat(line.uomId()).isEqualTo(c.box()));
        UUID x1 = submitted(c, fromSource(first, suggestion));

        UUID second = order(c, c.milk(), "40");
        PickSuggestionService.Suggestion after = suggestFor(c, second);
        assertThat(text(c, after))
                .as("phần X1 đang chờ duyệt đã chọn thì trừ ra")
                .containsExactly("L3 A-04 4", "L4 B-01 36");
        UUID x2 = submitted(c, fromSource(second, after));

        assertThat(pick(c, c.screw(), "600")).containsExactly("null A-04 500", "null null 100");

        // Duyệt phiếu lập sau trước: không dòng nào bị ghi nhận.
        assertThat(lotChecks(c, x2)).isEmpty();
        approve(c, x2);
        approve(c, x1);
        assertThat(lotChecks(c, x1)).isEmpty();
        assertThat(lotChecks(c, x2)).isEmpty();
        assertThat(deviations(c)).isEmpty();
        assertPlacesMatchBalances(c);
    }

    @Test
    void draftsDoNotHideStockAndAnExpiredLotIsUsableThroughItsExpiryDate() {
        Company c = stocked("PD");
        UUID source = order(c, c.milk(), "30");
        as(c, c.keeper(), () -> moves.createFromSource(fromSource(source, suggestFor(c, source))), KEEPER);

        assertThat(pick(c, c.milk(), "30")).as("phiếu nháp không giấu hàng").containsExactly("L2 A-02 30");
        PickSuggestionService.Suggestion lastDay = as(
                c,
                c.keeper(),
                () -> picks.forItem(c.main(), c.milk(), new BigDecimal("40"), LocalDate.of(2026, 12, 31)),
                KEEPER);
        assertThat(text(c, lastDay)).containsExactly("L1 A-03 10", "L2 A-02 30");
    }

    @Test
    void takingALaterLotOrAnExpiredOneIsRecordedButNotBlocked() {
        Company c = stocked("PV");
        UUID first = orderOfCartons(c, "4", "96");
        approve(c, submitted(c, fromSource(first, suggestFor(c, first))));

        UUID second = order(c, c.milk(), "40");
        UUID x2 = submitted(c, picked(c, second, "40", "L4", "B-01"));
        assertThat(lotChecks(c, x2))
                .as("người duyệt thấy trước khi duyệt")
                .singleElement()
                .satisfies(check -> {
                    assertThat(check.issue()).isEqualTo(LotIssue.SKIPPED_EARLIER);
                    assertThat(check.skippedLotNo()).isEqualTo("L3");
                });
        StockMove posted = approve(c, x2);
        assertThat(posted.sortedLines().get(0).getLotIssue()).isEqualTo(LotIssue.SKIPPED_EARLIER);

        UUID scrap = order(c, c.milk(), "10");
        UUID disposal = submitted(c, picked(c, scrap, "10", "L1", "A-03"));
        approve(c, disposal);
        assertThat(lotChecks(c, disposal))
                .extracting(StockMoveService.LotCheck::issue)
                .containsExactly(LotIssue.EXPIRED);

        assertThat(deviations(c))
                .extracting(LotDeviation::lotNo, LotDeviation::lotIssue, LotDeviation::skippedLotNo)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("L4", LotIssue.SKIPPED_EARLIER, "L3"),
                        org.assertj.core.groups.Tuple.tuple("L1", LotIssue.EXPIRED, null));

        integrityJob.run();
        assertThat(number(c, "select count(*) from plt.document_integrity_issue"))
                .as("nhận xét của hệ thống không vào mã băm của phiếu")
                .isEqualByComparingTo("0");
    }

    @Test
    void putAwayPrefersTheFixedBinThenTheSameLotThenTheSameItemThenAnEmptyBin() {
        Company c = stocked("PC");
        setting(c, c.milk(), new ItemWarehouseSettingService.Values(c.bin("A-01"), null, null));
        setting(c, c.cloth(), new ItemWarehouseSettingService.Values(c.bin("A-05"), null, null));
        as(c, c.keeper(), () -> moves.create(opening(c, DAY, stock(c.screw(), null, null, "B-02", "1"))), KEEPER);

        List<PutAwayService.PutAwaySuggestion> suggestions =
                as(c, c.keeper(), () -> putAway.suggest(c.main(), c.milk(), "L4"), KEEPER);
        assertThat(suggestions)
                .extracting(PutAwayService.PutAwaySuggestion::locationCode, PutAwayService.PutAwaySuggestion::reason)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("A-01", PutAwayReason.FIXED),
                        org.assertj.core.groups.Tuple.tuple("B-01", PutAwayReason.SAME_LOT),
                        org.assertj.core.groups.Tuple.tuple("A-02", PutAwayReason.SAME_ITEM),
                        org.assertj.core.groups.Tuple.tuple("A-03", PutAwayReason.SAME_ITEM),
                        org.assertj.core.groups.Tuple.tuple("A-04", PutAwayReason.SAME_ITEM),
                        org.assertj.core.groups.Tuple.tuple("A-06", PutAwayReason.EMPTY));

        // Ô cố định thì không ngừng dùng được.
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> {
                            Location bin = locations.get(c.bin("A-05"));
                            return locations.update(
                                    bin.requireId(),
                                    Objects.requireNonNull(bin.getVersion()),
                                    bin.getName(),
                                    bin.getParentId(),
                                    MasterStatus.INACTIVE,
                                    bin.getPickOrder());
                        },
                        MASTER))
                .satisfies(e -> assertCode(e, MasterDataErrorCode.IN_USE));
    }

    @Test
    void movingBetweenBinsLeavesQuantityAndValueAloneAndRespectsPendingIssues() {
        Company c = stocked("PM");
        BigDecimal value = number(c, "select sum(value) from inv.stock_balance");
        UUID source = order(c, c.screw(), "600");
        UUID x3 = submitted(c, fromSource(source, suggestFor(c, source)));

        assertThatThrownBy(() -> move(c, line(c.screw(), null, null, "A-06", "250")))
                .satisfies(e -> assertCode(e, InventoryErrorCode.BIN_TRANSFER_CONFLICT))
                .satisfies(e -> assertThat(
                                ((BusinessException) e).violations().get(0).message())
                        .contains("chỉ chuyển được 200", "10/01/2027"));
        assertThatThrownBy(() -> move(c, line(c.screw(), null, null, "A-06", "301")))
                .satisfies(e -> assertCode(e, InventoryErrorCode.INSUFFICIENT_STOCK));
        assertThat(move(c, line(c.screw(), null, null, "A-06", "200"))).hasSize(1);
        assertThat(at(c, c.screw(), null)).isEqualByComparingTo("100");
        assertThat(at(c, c.screw(), "A-06")).isEqualByComparingTo("200");
        assertThat(at(c, c.screw(), "A-04")).isEqualByComparingTo("500");
        assertThat(number(c, "select sum(value) from inv.stock_balance")).isEqualByComparingTo(value);

        approve(c, x3);
        assertThat(at(c, c.screw(), "A-04")).isEqualByComparingTo("0");
        assertThat(at(c, c.screw(), null)).isEqualByComparingTo("0");
        assertThat(at(c, c.screw(), "A-06")).isEqualByComparingTo("200");
        assertPlacesMatchBalances(c);

        // Một lần gửi nhiều dòng: dòng sau lấy được hàng dòng trước vừa đưa tới; đơn vị tính quy đổi.
        assertThat(move(
                        c,
                        line(c.milk(), "L4", "B-01", "A-05", "2", c.carton()),
                        line(c.milk(), "L4", "A-05", "A-06", "48")))
                .hasSize(2)
                .extracting(BinTransfer::getBatchId)
                .containsOnly(transferPage(c).get(0).getBatchId());
        assertThat(at(c, c.milk(), "A-06")).isEqualByComparingTo("48");

        // Một dòng hỏng thì cả lần gửi không có tác dụng.
        assertThatThrownBy(() -> move(
                        c,
                        line(c.milk(), "L4", "A-06", "A-05", "8"),
                        line(c.milk(), "L4", "A-05", "A-05", "8"),
                        line(c.milk(), "KHONG-CO", "A-06", "A-05", "8"),
                        line(c.screw(), "L1", "A-06", "A-05", "8")))
                .satisfies(e -> assertCode(e, InventoryErrorCode.BIN_TRANSFER_INVALID))
                .satisfies(e -> assertThat(((BusinessException) e).violations()).hasSize(3));
        assertThat(at(c, c.milk(), "A-06")).isEqualByComparingTo("48");
    }

    @Test
    void goodsPutAwayMustComeBackBeforeTheirReceiptIsReversed() {
        Company c = company("PR");
        StockMove receipt = post(c, opening(c, DAY, stock(c.screw(), null, null, null, "10")));
        move(c, line(c.screw(), null, null, "A-06", "10"));
        UUID reversal = as(c, c.keeper(), () -> moves.reverse(receipt.requireId(), null, null), KEEPER)
                .requireId();
        as(c, c.keeper(), () -> moves.submit(reversal, null), KEEPER);
        assertThatThrownBy(() -> approve(c, reversal))
                .satisfies(e -> assertCode(e, InventoryErrorCode.REVERSAL_NOT_POSSIBLE));

        move(c, line(c.screw(), null, "A-06", null, "10"));
        approve(c, reversal);
        assertThat(number(c, "select sum(quantity) from inv.stock_balance")).isEqualByComparingTo("0");
        assertPlacesMatchBalances(c);
    }

    @Test
    void twoPeopleCannotEmptyTheSameBinAndAMoveNeverBreaksAnIssueBeingApproved() {
        Company c = stocked("PX");
        AtomicInteger next = new AtomicInteger();
        List<String> targets = List.of("A-05", "A-06");
        List<Concurrency.Outcome<Integer>> both = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
            String target = targets.get(next.getAndIncrement());
            return move(c, line(c.milk(), "L3", "A-01", target, "50")).size();
        });
        assertThat(both.stream().filter(Concurrency.Outcome::isSuccess)).hasSize(1);
        assertThat(both.stream().filter(outcome -> !outcome.isSuccess()))
                .singleElement()
                .satisfies(outcome ->
                        assertCode(Objects.requireNonNull(outcome.error()), InventoryErrorCode.INSUFFICIENT_STOCK));

        for (int round = 0; round < 5; round++) {
            UUID issue = submitted(c, picked(c, order(c, c.milk(), "10"), "10", "L4", "B-01"));
            AtomicInteger role = new AtomicInteger();
            List<Concurrency.Outcome<String>> race = Concurrency.runTogether(2, Duration.ofSeconds(30), () -> {
                if (role.getAndIncrement() == 0) {
                    return approve(c, issue).getStatus().name();
                }
                BigDecimal all = at(c, c.milk(), "B-01");
                move(c, line(c.milk(), "L4", "B-01", "A-02", all.toPlainString()));
                return "MOVED";
            });
            // Phiếu luôn ghi sổ được. Người chuyển bị từ chối, trừ khi đọc tồn sau lúc phiếu đã ghi sổ xong.
            assertThat(moveStatus(c, issue)).isEqualTo("POSTED");
            race.stream()
                    .filter(outcome -> !outcome.isSuccess())
                    .forEach(outcome -> assertThat(
                                    ((BusinessException) Objects.requireNonNull(outcome.error())).errorCode())
                            .isIn(InventoryErrorCode.BIN_TRANSFER_CONFLICT, InventoryErrorCode.INSUFFICIENT_STOCK));
            BigDecimal left = at(c, c.milk(), "B-01");
            if (left.signum() == 0) {
                move(
                        c,
                        line(
                                c.milk(),
                                "L4",
                                "A-02",
                                "B-01",
                                at(c, c.milk(), "L4", "A-02").toPlainString()));
            }
            assertPlacesMatchBalances(c);
        }
    }

    @ParameterizedTest
    @EnumSource(CostingMethod.class)
    void placesAlwaysAddUpToTheWarehouseBalance(CostingMethod method) {
        Company c = company("PZ" + method.name().charAt(0));
        if (method != CostingMethod.MOVING_AVERAGE) {
            long version = as(c, c.keeper(), () -> policies.current().version(), MASTER);
            as(c, c.keeper(), () -> policies.change(version, method), MASTER);
        }
        // Hạt giống cố định: đỏ thì chạy lại vẫn đỏ ở đúng bước đó.
        Random random = new Random(20270110);
        String[] places = {"A-01", "A-02", "A-03", "B-01", null};
        String[] lots = {"R1", "R2", "R3"};
        List<UUID> posted = new ArrayList<>();
        for (int step = 0; step < 60; step++) {
            String place = places[random.nextInt(places.length)];
            boolean milk = random.nextBoolean();
            UUID item = milk ? c.milk() : c.screw();
            String lot = milk ? lots[random.nextInt(lots.length)] : null;
            int kind = step < 6 ? 0 : random.nextInt(6);
            switch (kind) {
                case 0 ->
                    posted.add(post(
                                    c,
                                    opening(
                                            c,
                                            DAY,
                                            stock(
                                                    item,
                                                    lot,
                                                    milk ? LocalDate.of(2027, 3, 1) : null,
                                                    place,
                                                    String.valueOf(5 + random.nextInt(20)))))
                            .requireId());
                case 1 -> {
                    UUID source = order(c, item, String.valueOf(1 + random.nextInt(8)));
                    PickSuggestionService.Suggestion suggestion = suggestFor(c, source);
                    if (!suggestion.lines().isEmpty()) {
                        posted.add(approve(c, submitted(c, fromSource(source, suggestion)))
                                .requireId());
                    }
                }
                case 2, 3 -> {
                    Map<String, Object> from = randomSpot(c, random);
                    String to = places[random.nextInt(places.length)];
                    BigDecimal value = number(c, "select sum(value) from inv.stock_balance");
                    if (!Objects.equals(from.get("location"), to)) {
                        move(
                                c,
                                line(
                                        (UUID) from.get("item_id"),
                                        (String) from.get("lot_no"),
                                        (String) from.get("location"),
                                        to,
                                        "1"));
                    }
                    assertThat(number(c, "select sum(value) from inv.stock_balance"))
                            .isEqualByComparingTo(value);
                }
                case 4 -> {
                    Map<String, Object> from = randomSpot(c, random);
                    posted.add(post(c, toOther(c, from)).requireId());
                }
                default -> tryReverse(c, posted.remove(random.nextInt(posted.size())));
            }
            assertPlacesMatchBalances(c);
        }
        countEverythingShortByOne(c);
        assertPlacesMatchBalances(c);
        if (method == CostingMethod.FIFO) {
            assertThat(number(c, """
                            select count(*) from inv.stock_balance b where b.quantity <> (
                                select coalesce(sum(l.remaining_quantity), 0) from inv.cost_layer l
                                where l.item_id = b.item_id and l.warehouse_id = b.warehouse_id)
                            """)).isEqualByComparingTo("0");
        }
    }

    @Test
    void theBaseUomIsAcceptedOnIssueLinesOfASourceOnly() {
        Company c = stocked("PU");
        UUID source = UUID.randomUUID();
        UUID sourceLine = UUID.randomUUID();
        receiptSource.register(
                source,
                new SourceDraft(
                        c.main(),
                        null,
                        null,
                        List.of(new SourceDraft.Line(
                                sourceLine, c.milk(), c.carton(), new BigDecimal("2"), new BigDecimal("240000")))));
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> moves.createFromSource(new StockMoveService.SourceInput(
                                TestStockMoveSources.RECEIPT_TYPE,
                                source,
                                DAY,
                                null,
                                List.of(sourceLine(sourceLine, c.box(), "48", "L4", null)))),
                        KEEPER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_MOVE_INVALID));

        UUID cartons = orderOfCartons(c, "4", "96");
        UUID cartonLine = issueSource.draft(cartons).lines().get(0).sourceLineId();
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> moves.createFromSource(fromLines(
                                cartons, List.of(sourceLine(cartonLine, c.box(), "97", "L4", c.bin("B-01"))))),
                        KEEPER))
                .as("trần tính theo đơn vị cơ sở: 96 hộp")
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_MOVE_INVALID))
                .satisfies(e -> assertThat(
                                ((BusinessException) e).violations().get(0).message())
                        .contains("96"));
        assertThatThrownBy(() -> as(
                        c,
                        c.keeper(),
                        () -> moves.createFromSource(fromLines(
                                cartons, List.of(sourceLine(cartonLine, c.carton(), "1", "L4", c.bin("B-01"))))),
                        KEEPER))
                .as("đơn vị của nguồn không nêu lại")
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_MOVE_INVALID));
    }

    @Test
    void movesAndSettingsStayInsideTheKeepersOrgUnitAndTenant() {
        Company c = stocked("PS");
        Company stranger = company("PT");
        UUID keeper = UUID.randomUUID();
        post(c, openingAt(c, c.other(), DAY, stock(c.screw(), null, null, null, "5")));
        assertThatThrownBy(() -> AsTenantUser.callWithScopedGrants(
                        c.tenant(),
                        keeper,
                        c.orgA(),
                        () -> transfers.transfer(
                                c.other(),
                                null,
                                List.of(new BinTransferService.LineInput(
                                        c.screw(), null, null, c.bin("A-01"), BigDecimal.ONE, null))),
                        KEEPER))
                .satisfies(e -> assertCode(e, CommonErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> AsTenantUser.callWithScopedGrants(
                        c.tenant(),
                        keeper,
                        c.orgA(),
                        () -> settings.change(
                                c.other(),
                                c.screw(),
                                0,
                                new ItemWarehouseSettingService.Values(null, BigDecimal.TEN, null)),
                        KEEPER))
                .satisfies(e -> assertCode(e, CommonErrorCode.FORBIDDEN));
        assertThat(AsTenantUser.callWithScopedGrants(
                        c.tenant(),
                        keeper,
                        c.orgA(),
                        () -> transfers.transfer(
                                c.main(),
                                "Dồn ô",
                                List.of(new BinTransferService.LineInput(
                                        c.screw(), null, null, c.bin("A-06"), BigDecimal.ONE, null))),
                        KEEPER))
                .hasSize(1);

        assertThat(as(
                                stranger,
                                stranger.keeper(),
                                () -> transfers.page(null, null, null, PageRequest.of(0, 10)),
                                KEEPER)
                        .getContent())
                .isEmpty();
        assertThatThrownBy(() -> as(
                        stranger,
                        stranger.keeper(),
                        () -> picks.forItem(c.main(), c.milk(), BigDecimal.ONE, null),
                        KEEPER))
                .satisfies(e -> assertCode(e, CommonErrorCode.NOT_FOUND));
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "update inv.bin_transfer set quantity = 1"))
                .as("lần chuyển ô chỉ thêm")
                .isEqualTo("42501");
    }

    @Test
    void theApiAsksSuggestsMovesAndKeepsSettingsUnderIfMatch() throws Exception {
        Company c = stocked("PA");
        var keeper = authentication(TestPrincipals.user(c.tenant(), c.keeper(), KEEPER));
        String setting = "/api/item-warehouse-settings/" + c.main() + "/" + c.milk();
        String body =
                "{\"fixedLocationId\":\"" + c.bin("A-01") + "\",\"minQuantity\":\"250\",\"expiryWarningDays\":60}";

        mvc.perform(get(setting).with(keeper)).andExpect(status().isNotFound());
        mvc.perform(put(setting)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(keeper))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(put(setting)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(keeper))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.minQuantity").value("250.0000"));
        mvc.perform(put(setting)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(keeper))
                .andExpect(status().isConflict());
        mvc.perform(put("/api/item-warehouse-settings/" + c.main() + "/" + c.screw())
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(keeper))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("MEP-INV-ITEM-SETTING-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("expiryWarningDays"));

        UUID source = orderOfCartons(c, "4", "96");
        mvc.perform(get("/api/pick-suggestions?sourceDocType=" + TestStockMoveSources.ISSUE_TYPE + "&sourceDocId="
                                + source)
                        .with(keeper))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.lines[0].lotNo").value("L2"))
                .andExpect(jsonPath("$.demands[0].shortage").value("0.0000"));
        mvc.perform(get("/api/pick-suggestions?warehouseId=" + c.main()).with(keeper))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/put-away-suggestions?warehouseId=" + c.main() + "&itemId=" + c.milk())
                        .with(keeper))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].reason").value("FIXED"));

        mvc.perform(ApiRequests.postJson(
                                "/api/bin-transfers",
                                "{\"warehouseId\":\"" + c.main() + "\",\"lines\":[{\"itemId\":\"" + c.screw()
                                        + "\",\"toLocationId\":\"" + c.bin("A-06") + "\",\"quantity\":\"10\"}]}")
                        .with(keeper))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].quantity").value("10.0000"))
                .andExpect(jsonPath("$[0].baseUomId").isNotEmpty())
                .andExpect(jsonPath("$[0].lotNo").isEmpty());
        mvc.perform(ApiRequests.postJson(
                                "/api/bin-transfers",
                                "{\"warehouseId\":\"" + c.main() + "\",\"lines\":[{\"itemId\":\"" + c.milk()
                                        + "\",\"lotNo\":\"L2\",\"fromLocationId\":\"" + c.bin("A-02")
                                        + "\",\"toLocationId\":\"" + c.bin("A-05") + "\",\"quantity\":\"1\"}]}")
                        .with(keeper))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].lotNo").value("L2"));
        String settings = "/api/item-warehouse-settings?warehouseId=" + c.main() + "&q=";
        mvc.perform(get(settings + "sua").with(keeper))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].itemId").value(c.milk().toString()));
        mvc.perform(get(settings + "khong co mat hang nay").with(keeper))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/stock-location-balances?locationId=" + c.bin("A-06"))
                        .with(keeper))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].locationId").value(c.bin("A-06").toString()))
                .andExpect(jsonPath("$.items[0].quantity").value("10.0000"));
        mvc.perform(get("/api/bin-transfers?locationId=" + c.bin("A-06")).with(keeper))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get("/api/lot-deviations?from=2027-01-01&to=2027-01-31").with(keeper))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(ApiRequests.postJson("/api/bin-transfers", "{\"warehouseId\":\"" + c.main() + "\",\"lines\":[]}")
                        .with(keeper))
                .andExpect(status().isBadRequest());
        var reader = authentication(TestPrincipals.newUser(c.tenant(), "inventory.stock-balance:read"));
        mvc.perform(get("/api/bin-transfers").with(reader)).andExpect(status().isForbidden());
    }

    @Test
    void locationsAndSettingsAreImportedInAnyRowOrderAndBlankCellsKeepWhatWasDeclared() {
        Company c = company("PI");
        ImportTarget bins = target("LOCATION");
        List<ImportRecord> rows = List.of(
                row(
                        2,
                        "warehouse_code",
                        "PI-K1",
                        "code",
                        "C-01-1",
                        "name",
                        "Ô 1",
                        "type",
                        "BIN",
                        "parent_code",
                        "C-01"),
                row(3, "warehouse_code", "PI-K1", "code", "C-01", "name", "Kệ 1", "type", "RACK", "parent_code", "C"),
                row(4, "warehouse_code", "PI-K1", "code", "C", "name", "Khu C", "type", "ZONE", "pick_order", "5"));
        assertThat(issues(c, bins, rows)).isEmpty();
        as(c, c.keeper(), () -> commit(bins, rows), MASTER);
        assertThat(number(c, "select count(*) from md.location where code like 'C%'"))
                .isEqualByComparingTo("3");
        assertThat(issues(
                        c,
                        bins,
                        List.of(
                                row(2, "warehouse_code", "PI-K1", "code", "c-01", "name", "Trùng", "type", "ZONE"),
                                row(3, "warehouse_code", "PI-K1", "code", "D-1", "name", "Lạc", "type", "BIN"),
                                row(4, "warehouse_code", "KHONG", "code", "D-2", "name", "Lạc", "type", "ZONE"))))
                .extracting(ImportIssue::rowNo)
                .containsExactly(2, 3, 4);

        ImportTarget setting = target("ITEM_WAREHOUSE_SETTING");
        List<ImportRecord> first = List.of(row(
                2,
                "warehouse_code",
                "PI-K1",
                "item_code",
                "PI-SUA",
                "fixed_location_code",
                "C-01-1",
                "expiry_warning_days",
                "60"));
        assertThat(issues(c, setting, first)).isEmpty();
        as(c, c.keeper(), () -> commit(setting, first), KEEPER);
        List<ImportRecord> second =
                List.of(row(2, "warehouse_code", "PI-K1", "item_code", "PI-SUA", "min_quantity", "250"));
        as(c, c.keeper(), () -> commit(setting, second), KEEPER);
        ItemWarehouseSetting saved = as(c, c.keeper(), () -> settings.get(c.main(), c.milk()), KEEPER);
        assertThat(saved.getExpiryWarningDays()).isEqualTo(60);
        assertThat(saved.getFixedLocationId()).isNotNull();
        assertThat(saved.getMinQuantity()).isEqualByComparingTo("250");
        assertThat(issues(
                        c,
                        setting,
                        List.of(
                                row(2, "warehouse_code", "PI-K1", "item_code", "PI-SUA", "fixed_location_code", "C"),
                                row(3, "warehouse_code", "PI-K1", "item_code", "PI-OC", "expiry_warning_days", "5"),
                                row(4, "warehouse_code", "PI-K1", "item_code", "PI-VAI"))))
                .extracting(ImportIssue::column)
                .containsExactly("fixed_location_code", "expiry_warning_days", "fixed_location_code");
    }

    @Test
    void thePickingListMergesPlacesAlongTheRouteAndSharesThemBetweenTheMoves() throws Exception {
        Company c = stocked("PL");
        UUID first = orderOfCartons(c, "4", "96");
        UUID x1 = submitted(c, fromSource(first, suggestFor(c, first)));
        UUID second = order(c, c.milk(), "40");
        UUID x2 = submitted(c, fromSource(second, suggestFor(c, second)));
        UUID third = order(c, c.screw(), "600");
        UUID x3 = submitted(c, fromSource(third, suggestFor(c, third)));

        PickingList list = pickingList(c, x1, x2, x3);
        assertThat(list.lines())
                .extracting(PlacementIT::text)
                .containsExactly(
                        "A-01 PL-SUA L3 50 = 1:50",
                        "A-02 PL-SUA L2 30 = 1:30",
                        "A-04 PL-OC null 500 = 3:500",
                        "A-04 PL-SUA L3 20 = 1:16 2:4",
                        "B-01 PL-SUA L4 36 = 2:36",
                        "null PL-OC null 100 = 3:100");
        assertThat(list.lines().stream()
                        .map(PickingList.PickingLine::quantity)
                        .reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("736");

        var keeper = authentication(TestPrincipals.user(c.tenant(), c.keeper(), KEEPER));
        String url = "/api/picking-list/export?moveIds=" + x1 + "," + x2 + "," + x3 + "&format=";
        byte[] pdf = mvc.perform(get(url + "PDF").with(keeper))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(document))
                    .contains("DANH SÁCH LẤY HÀNG - KHO PL-K1", "A-04", "Chưa xếp ô", "15/03/2027");
        }
        byte[] xlsx = mvc.perform(get(url + "XLSX").with(keeper))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(SheetReader.read(xlsx, SheetReader.Format.XLSX, ',', 100))
                .anySatisfy(row -> assertThat(row.cells()).contains("PL-SUA - Sữa", "L4", "36", "(2)\u00a036"));

        approve(c, x1);
        assertThatThrownBy(() -> pickingList(c, x1, x2))
                .as("đã ghi sổ thì hàng đã đi")
                .satisfies(e -> assertCode(e, DocumentErrorCode.DOCUMENT_INVALID_STATE));
        UUID receipt = submitted(c, opening(c, DAY, stock(c.screw(), null, null, "B-02", "1")));
        assertThatThrownBy(() -> pickingList(c, receipt)).satisfies(e -> assertCode(e, CommonErrorCode.VALIDATION));
        assertThatThrownBy(() -> pickingList(c)).satisfies(e -> assertCode(e, CommonErrorCode.VALIDATION));
    }

    @Test
    void warningsNameItemsBelowTheMinimumOfTheWarehouseAndLotsAboutToExpire() throws Exception {
        Company c = stocked("PW");
        UUID candy = AsTenantUser.callAsUser(
                c.tenant(),
                UUID.randomUUID(),
                () -> items.create("PW-KEO", "Kẹo", ItemType.MERCHANDISE, null, c.box(), ItemTracking.NONE, false, null)
                        .requireId(),
                MASTER);
        setting(c, c.milk(), new ItemWarehouseSettingService.Values(null, new BigDecimal("250"), 60));
        setting(c, c.screw(), new ItemWarehouseSettingService.Values(null, new BigDecimal("500"), null));
        setting(c, c.cloth(), new ItemWarehouseSettingService.Values(null, new BigDecimal("100"), null));
        setting(c, candy, new ItemWarehouseSettingService.Values(null, new BigDecimal("20"), null));
        inTenant(
                c,
                () -> inventory.reserve(
                        "TEST_ORDER",
                        UUID.randomUUID(),
                        List.of(
                                new InventoryApi.ReserveLine(
                                        UUID.randomUUID(), c.milk(), c.main(), new BigDecimal("60")),
                                new InventoryApi.ReserveLine(
                                        UUID.randomUUID(), c.screw(), c.main(), new BigDecimal("350")))));

        assertThat(as(c, c.keeper(), () -> alerts.lowStock(c.main(), firstPage()), KEEPER)
                        .items())
                .extracting(
                        StockAlertService.LowStockItem::itemCode,
                        low -> plain(low.available()),
                        low -> plain(low.shortage()),
                        low -> plain(low.expiredQuantity()))
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("PW-KEO", "0", "20", "0"),
                        org.assertj.core.groups.Tuple.tuple("PW-OC", "450", "50", "0"),
                        org.assertj.core.groups.Tuple.tuple("PW-SUA", "150", "100", "10"));

        assertThat(expiring(c)).as("báo trước 60 ngày").containsExactly("L1 -10 10", "L2 10 30");
        as(
                c,
                c.keeper(),
                () -> settings.change(
                        c.main(), c.milk(), 1, new ItemWarehouseSettingService.Values(null, new BigDecimal("250"), 90)),
                KEEPER);
        assertThat(expiring(c))
                .as("báo trước 90 ngày; một lô ở nhiều ô là một dòng")
                .containsExactly("L1 -10 10", "L2 10 30", "L3 64 70", "L4 64 100");

        // Mặt hàng ngừng dùng thì thôi nhắc.
        as(
                c,
                c.keeper(),
                () -> items.update(candy, 0, "Kẹo", AccountingGroup.MERCHANDISE, null, MasterStatus.INACTIVE),
                MASTER);
        var keeper = authentication(TestPrincipals.user(c.tenant(), c.keeper(), KEEPER));
        mvc.perform(get("/api/low-stock-items?size=1&page=1").with(keeper))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].itemCode").value("PW-SUA"))
                .andExpect(jsonPath("$.items[0].shortage").value("100.0000"));
        mvc.perform(get("/api/expiring-lots?warehouseId=" + c.other()).with(keeper))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(0));
        mvc.perform(get("/api/expiring-lots").with(authentication(TestPrincipals.newUser(c.tenant()))))
                .andExpect(status().isForbidden());
    }

    // ---- hỗ trợ ----

    private PickingList pickingList(Company c, UUID... moveIds) {
        return as(c, c.keeper(), () -> pickingLists.of(List.of(moveIds)), KEEPER);
    }

    /** "ô mặt-hàng lô số-lượng = phiếu:phần ...". */
    private static String text(PickingList.PickingLine line) {
        StringBuilder text = new StringBuilder(
                line.locationCode() + " " + line.itemCode() + " " + line.lotNo() + " " + plain(line.quantity()) + " =");
        line.parts()
                .forEach(part ->
                        text.append(" ").append(part.sequence()).append(":").append(plain(part.quantity())));
        return text.toString();
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static PageQuery firstPage() {
        return new PageQuery(0, 50, Sort.unsorted());
    }

    /** "lô số-ngày-còn-lại tồn". */
    private List<String> expiring(Company c) {
        return as(c, c.keeper(), () -> alerts.expiringLots(c.main(), firstPage()), KEEPER).items().stream()
                .map(lot -> lot.lotNo() + " " + lot.daysLeft() + " " + plain(lot.quantity()))
                .toList();
    }

    /** Tồn ban đầu của số tính tay mục 11.1. */
    private Company stocked(String code) {
        Company c = company(code);
        receive(c, LocalDate.of(2026, 10, 1), stock(c.milk(), "L1", LocalDate.of(2026, 12, 31), "A-03", "10"));
        receive(c, LocalDate.of(2026, 11, 3), stock(c.cloth(), "B1", null, "B-03", "40"));
        receive(c, LocalDate.of(2026, 12, 1), stock(c.cloth(), "A9", null, "B-04", "60"));
        receive(
                c,
                LocalDate.of(2026, 12, 2),
                stock(c.milk(), "L3", LocalDate.of(2027, 3, 15), "A-01", "50"),
                stock(c.milk(), "L3", LocalDate.of(2027, 3, 15), "A-04", "20"),
                stock(c.screw(), null, null, "A-04", "500"),
                stock(c.screw(), null, null, null, "300"));
        receive(c, LocalDate.of(2026, 12, 5), stock(c.milk(), "L2", LocalDate.of(2027, 1, 20), "A-02", "30"));
        receive(c, LocalDate.of(2026, 12, 20), stock(c.milk(), "L4", LocalDate.of(2027, 3, 15), "B-01", "100"));
        return c;
    }

    private Company company(String code) {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgA = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID orgB = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID approver = UUID.randomUUID();
        UUID director = UUID.randomUUID();
        return AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    UUID box = uoms.create(code + "-HOP", "Hộp", 0).requireId();
                    UUID carton = uoms.create(code + "-THUNG", "Thùng", 2).requireId();
                    UUID milk = items.create(
                                    code + "-SUA", "Sữa", ItemType.MERCHANDISE, null, box, ItemTracking.LOT, true, null)
                            .requireId();
                    conversions.create(milk, carton, new BigDecimal("24"));
                    UUID cloth = items.create(
                                    code + "-VAI",
                                    "Vải",
                                    ItemType.RAW_MATERIAL,
                                    null,
                                    box,
                                    ItemTracking.LOT,
                                    false,
                                    null)
                            .requireId();
                    UUID screw = items.create(
                                    code + "-OC",
                                    "Ốc",
                                    ItemType.RAW_MATERIAL,
                                    null,
                                    box,
                                    ItemTracking.NONE,
                                    false,
                                    null)
                            .requireId();
                    UUID main = warehouses
                            .create(code + "-K1", "Kho 1", WarehouseType.STANDARD, orgA, null)
                            .requireId();
                    UUID other = warehouses
                            .create(code + "-K2", "Kho 2", WarehouseType.STANDARD, orgB, null)
                            .requireId();
                    Map<String, UUID> bins = new HashMap<>();
                    for (String zone : List.of("A", "B")) {
                        UUID root = locations
                                .create(main, zone, "Khu " + zone, LocationType.ZONE, null, null)
                                .requireId();
                        for (int i = 1; i <= (zone.equals("A") ? 6 : 4); i++) {
                            String name = zone + "-0" + i;
                            bins.put(
                                    name,
                                    locations
                                            .create(
                                                    main,
                                                    name,
                                                    "Ô " + name,
                                                    LocationType.BIN,
                                                    root,
                                                    zone.equals("A") ? i * 10 : null)
                                            .requireId());
                        }
                    }
                    flows.create(
                            "STOCK_COUNT",
                            "Kiểm kê",
                            null,
                            null,
                            1,
                            true,
                            List.of(roleOf(approver, "KTT"), roleOf(director, "GD")));
                    return new Company(
                            tenant,
                            orgA,
                            orgB,
                            box,
                            carton,
                            milk,
                            cloth,
                            screw,
                            main,
                            other,
                            bins,
                            UUID.randomUUID(),
                            approver,
                            director);
                },
                MASTER);
    }

    private UUID roleOf(UUID user, String name) {
        UUID role = access.createRole(name, null, Set.of()).role().requireId();
        access.registerUser(user, "Người duyệt " + name);
        access.assignRole(user, role, null, null);
        return role;
    }

    private record Stock(
            UUID item,
            @Nullable String lot,
            @Nullable LocalDate expiry,
            @Nullable String place,
            String quantity) {}

    private static Stock stock(
            UUID item, @Nullable String lot, @Nullable LocalDate expiry, @Nullable String place, String quantity) {
        return new Stock(item, lot, expiry, place, quantity);
    }

    private static StockMoveService.ManualInput opening(Company c, LocalDate day, Stock... lines) {
        return openingAt(c, c.main(), day, lines);
    }

    private static StockMoveService.ManualInput openingAt(Company c, UUID warehouse, LocalDate day, Stock... lines) {
        List<StockMoveService.LineInput> inputs = new ArrayList<>();
        for (Stock line : lines) {
            inputs.add(new StockMoveService.LineInput(
                    null,
                    line.item(),
                    c.box(),
                    new BigDecimal(line.quantity()),
                    new BigDecimal("1000"),
                    line.place() == null ? null : c.bin(line.place()),
                    null,
                    line.lot(),
                    line.expiry(),
                    null));
        }
        return new StockMoveService.ManualInput(MoveType.OPENING, day, warehouse, null, null, inputs);
    }

    private void receive(Company c, LocalDate day, Stock... lines) {
        post(c, opening(c, day, lines));
    }

    private StockMoveService.ManualInput toOther(Company c, Map<String, Object> from) {
        String location = (String) from.get("location");
        return new StockMoveService.ManualInput(
                MoveType.TRANSFER,
                DAY,
                c.main(),
                c.other(),
                null,
                List.of(new StockMoveService.LineInput(
                        null,
                        (UUID) from.get("item_id"),
                        c.box(),
                        BigDecimal.ONE,
                        null,
                        location == null ? null : c.bin(location),
                        null,
                        (String) from.get("lot_no"),
                        null,
                        null)));
    }

    /** Chứng từ xuất giả một dòng theo thùng, phần còn lại nêu cả theo hộp. */
    private UUID orderOfCartons(Company c, String cartons, String boxes) {
        UUID source = UUID.randomUUID();
        issueSource.register(
                source,
                new SourceDraft(
                        c.main(),
                        null,
                        null,
                        List.of(SourceDraft.Line.ofIssue(
                                UUID.randomUUID(),
                                c.milk(),
                                c.carton(),
                                new BigDecimal(cartons),
                                new BigDecimal(boxes)))));
        return source;
    }

    private UUID order(Company c, UUID item, String quantity) {
        UUID source = UUID.randomUUID();
        issueSource.register(
                source,
                new SourceDraft(
                        c.main(),
                        null,
                        null,
                        List.of(new SourceDraft.Line(
                                UUID.randomUUID(), item, c.box(), new BigDecimal(quantity), null))));
        return source;
    }

    private static StockMoveService.LineInput sourceLine(
            UUID sourceLineId, UUID uom, String quantity, @Nullable String lot, @Nullable UUID location) {
        return new StockMoveService.LineInput(
                sourceLineId, null, uom, new BigDecimal(quantity), null, location, null, lot, null, null);
    }

    private static StockMoveService.SourceInput fromLines(UUID source, List<StockMoveService.LineInput> lines) {
        return new StockMoveService.SourceInput(TestStockMoveSources.ISSUE_TYPE, source, DAY, null, lines);
    }

    /** Lập phiếu đúng theo gợi ý. */
    private static StockMoveService.SourceInput fromSource(UUID source, PickSuggestionService.Suggestion suggestion) {
        return fromLines(
                source,
                suggestion.lines().stream()
                        .map(line -> sourceLine(
                                Objects.requireNonNull(line.sourceLineId()),
                                line.uomId(),
                                line.quantity().toPlainString(),
                                line.lotNo(),
                                line.locationId()))
                        .toList());
    }

    private StockMoveService.SourceInput picked(Company c, UUID source, String quantity, String lot, String place) {
        return fromLines(
                source,
                List.of(sourceLine(
                        issueSource.draft(source).lines().get(0).sourceLineId(),
                        c.box(),
                        quantity,
                        lot,
                        c.bin(place))));
    }

    private UUID submitted(Company c, Object input) {
        UUID id = as(
                        c,
                        c.keeper(),
                        () -> input instanceof StockMoveService.ManualInput manual
                                ? moves.create(manual)
                                : moves.createFromSource((StockMoveService.SourceInput) input),
                        KEEPER)
                .requireId();
        as(c, c.keeper(), () -> moves.submit(id, null), KEEPER);
        return id;
    }

    private StockMove approve(Company c, UUID id) {
        StockMove posted = as(c, c.approver(), () -> moves.approve(id, 1, null, null), APPROVER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    private StockMove post(Company c, Object input) {
        return approve(c, submitted(c, input));
    }

    /** Đảo một phiếu; không hoàn được thì trả về nháp và xóa phiếu đảo. */
    private void tryReverse(Company c, UUID original) {
        UUID reversal = as(c, c.keeper(), () -> moves.reverse(original, null, null), KEEPER)
                .requireId();
        as(c, c.keeper(), () -> moves.submit(reversal, null), KEEPER);
        try {
            approve(c, reversal);
        } catch (BusinessException refused) {
            assertThat(refused.errorCode())
                    .isIn(InventoryErrorCode.REVERSAL_NOT_POSSIBLE, InventoryErrorCode.INSUFFICIENT_STOCK);
            as(c, c.approver(), () -> moves.returnToDraft(reversal, 1, "Hàng đã đi nơi khác"), APPROVER);
            long version = Objects.requireNonNull(
                    as(c, c.keeper(), () -> moves.get(reversal), KEEPER).getVersion());
            as(
                    c,
                    c.keeper(),
                    () -> {
                        moves.delete(reversal, version);
                        return true;
                    },
                    KEEPER);
        }
    }

    /** Kiểm kê kho chính: chỗ đầu tiên thiếu 1, các chỗ khác đúng số. */
    private void countEverythingShortByOne(Company c) {
        StockCount draft = as(c, c.keeper(), () -> counts.create(c.main(), DAY, null, List.of()), KEEPER);
        Map<UUID, String> lots = as(c, c.keeper(), () -> counts.lotNumbers(draft), KEEPER);
        List<StockCountService.LineInput> lines = new ArrayList<>();
        for (StockCountLine line : draft.sortedLines()) {
            BigDecimal counted = line.getSystemQuantity();
            lines.add(new StockCountService.LineInput(
                    line.getItemId(),
                    line.getLocationId(),
                    line.getLotId() == null ? null : lots.get(line.getLotId()),
                    lines.isEmpty() ? counted.subtract(BigDecimal.ONE) : counted,
                    null,
                    null));
        }
        UUID id = draft.requireId();
        StockCount counted = as(
                c,
                c.keeper(),
                () -> counts.update(id, Objects.requireNonNull(draft.getVersion()), DAY, null, lines),
                KEEPER);
        // Chuyển ô sau lúc chép số hệ thống: biên bản đã cũ, tính lại mới trình được.
        Map<String, Object> spot = randomSpot(c, new Random(1));
        String from = (String) spot.get("location");
        String to = "A-06";
        move(c, line((UUID) spot.get("item_id"), (String) spot.get("lot_no"), from, to, "1"));
        assertThatThrownBy(() -> as(c, c.keeper(), () -> counts.submit(counted.requireId(), null), KEEPER))
                .satisfies(e -> assertCode(e, InventoryErrorCode.STOCK_COUNT_STALE));
        move(c, line((UUID) spot.get("item_id"), (String) spot.get("lot_no"), to, from, "1"));

        StockCount submitted = as(c, c.keeper(), () -> counts.submit(id, null), KEEPER);
        StockCount first = as(
                c,
                c.approver(),
                () -> counts.approve(id, Objects.requireNonNull(submitted.getVersion()), null, null),
                APPROVER);
        StockCount posted = as(
                c,
                c.director(),
                () -> counts.approve(id, Objects.requireNonNull(first.getVersion()), null, null),
                APPROVER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
    }

    private static BinTransferService.LineInput rawLine(
            UUID item,
            @Nullable String lot,
            @Nullable UUID from,
            @Nullable UUID to,
            String quantity,
            @Nullable UUID uom) {
        return new BinTransferService.LineInput(item, lot, from, to, new BigDecimal(quantity), uom);
    }

    private record TransferLine(
            UUID item,
            @Nullable String lot,
            @Nullable String from,
            @Nullable String to,
            String quantity,
            @Nullable UUID uom) {}

    private static TransferLine line(
            UUID item, @Nullable String lot, @Nullable String from, @Nullable String to, String quantity) {
        return new TransferLine(item, lot, from, to, quantity, null);
    }

    private static TransferLine line(
            UUID item,
            @Nullable String lot,
            @Nullable String from,
            @Nullable String to,
            String quantity,
            @Nullable UUID uom) {
        return new TransferLine(item, lot, from, to, quantity, uom);
    }

    private List<BinTransfer> move(Company c, TransferLine... lines) {
        List<BinTransferService.LineInput> inputs = new ArrayList<>();
        for (TransferLine line : lines) {
            inputs.add(rawLine(
                    line.item(),
                    line.lot(),
                    line.from() == null ? null : c.bin(line.from()),
                    line.to() == null ? null : c.bin(line.to()),
                    line.quantity(),
                    line.uom()));
        }
        return as(c, c.keeper(), () -> transfers.transfer(c.main(), null, inputs), KEEPER);
    }

    private List<BinTransfer> transferPage(Company c) {
        return as(
                        c,
                        c.keeper(),
                        () -> transfers.page(
                                c.main(),
                                c.milk(),
                                null,
                                PageRequest.of(
                                        0,
                                        10,
                                        org.springframework.data.domain.Sort.by("id")
                                                .descending())),
                        KEEPER)
                .getContent();
    }

    private PickSuggestionService.Suggestion suggest(Company c, UUID item, String quantity) {
        return as(c, c.keeper(), () -> picks.forItem(c.main(), item, new BigDecimal(quantity), null), KEEPER);
    }

    private PickSuggestionService.Suggestion suggestFor(Company c, UUID source) {
        return as(c, c.keeper(), () -> picks.forSource(TestStockMoveSources.ISSUE_TYPE, source, null, null), KEEPER);
    }

    private List<String> pick(Company c, UUID item, String quantity) {
        return text(c, suggest(c, item, quantity));
    }

    /** "lô ô số-lượng" của từng dòng gợi ý. */
    private static List<String> text(Company c, PickSuggestionService.Suggestion suggestion) {
        return suggestion.lines().stream()
                .map(line -> line.lotNo() + " " + line.locationCode() + " "
                        + line.quantity().stripTrailingZeros().toPlainString())
                .toList();
    }

    private List<StockMoveService.LotCheck> lotChecks(Company c, UUID move) {
        return as(c, c.approver(), () -> moves.lotChecks(move), APPROVER);
    }

    private List<LotDeviation> deviations(Company c) {
        return as(
                        c,
                        c.keeper(),
                        () -> moves.lotDeviations(
                                DAY.withDayOfMonth(1), DAY.withDayOfMonth(31), c.main(), new CursorQuery(null, 50)),
                        KEEPER)
                .items();
    }

    private void setting(Company c, UUID item, ItemWarehouseSettingService.Values values) {
        as(c, c.keeper(), () -> settings.change(c.main(), item, 0, values), KEEPER);
    }

    private ImportTarget target(String kind) {
        return importTargets.stream()
                .filter(target -> target.kind().equals(kind))
                .findFirst()
                .orElseThrow();
    }

    private static ImportRecord row(int rowNo, String... cells) {
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < cells.length; i += 2) {
            values.put(cells[i], cells[i + 1]);
        }
        return new ImportRecord(rowNo, values);
    }

    private List<ImportIssue> issues(Company c, ImportTarget target, List<ImportRecord> rows) {
        String[] permissions = target.kind().equals("LOCATION") ? MASTER : KEEPER;
        return as(
                c, c.keeper(), () -> Objects.requireNonNull(tx.execute(status -> target.validate(rows))), permissions);
    }

    private boolean commit(ImportTarget target, List<ImportRecord> rows) {
        tx.executeWithoutResult(status -> target.commit(rows));
        return true;
    }

    private BigDecimal at(Company c, UUID item, @Nullable String place) {
        return at(c, item, null, place);
    }

    private BigDecimal at(Company c, UUID item, @Nullable String lot, @Nullable String place) {
        return inTenant(
                c,
                () -> jdbc.sql("""
                        select coalesce(sum(b.quantity), 0) from inv.stock_location_balance b
                        left join inv.lot l on l.id = b.lot_id
                        where b.item_id = :item and b.warehouse_id = :warehouse
                          and b.location_id is not distinct from cast(:place as uuid)
                          and (cast(:lot as text) is null or l.lot_no = :lot)
                        """)
                        .param("item", item)
                        .param("warehouse", c.main())
                        .param("place", place == null ? null : c.bin(place))
                        .param("lot", lot)
                        .query(BigDecimal.class)
                        .single());
    }

    private Map<String, Object> randomSpot(Company c, Random random) {
        List<Map<String, Object>> spots = inTenant(
                c, () -> jdbc.sql("""
                        select b.item_id, l.lot_no, p.code as location from inv.stock_location_balance b
                        left join inv.lot l on l.id = b.lot_id left join md.location p on p.id = b.location_id
                        where b.warehouse_id = :warehouse and b.quantity >= 1
                        order by b.item_id, l.lot_no, p.code
                        """).param("warehouse", c.main()).query().listOfRows());
        return spots.get(random.nextInt(spots.size()));
    }

    private String moveStatus(Company c, UUID move) {
        return inTenant(
                c,
                () -> jdbc.sql("select status from inv.stock_move where id = :id")
                        .param("id", move)
                        .query(String.class)
                        .single());
    }

    private void assertPlacesMatchBalances(Company c) {
        assertThat(number(c, """
                        select count(*) from inv.stock_balance b full join (
                            select item_id, warehouse_id, sum(quantity) as quantity, min(quantity) as lowest
                            from inv.stock_location_balance group by item_id, warehouse_id) p
                          on p.item_id = b.item_id and p.warehouse_id = b.warehouse_id
                        where coalesce(b.quantity, 0) <> coalesce(p.quantity, 0) or p.lowest < 0
                        """))
                .as("tổng theo ô bằng tồn của kho, không ô nào âm")
                .isEqualByComparingTo("0");
    }

    private BigDecimal number(Company c, String sql) {
        return inTenant(c, () -> jdbc.sql(sql).query(BigDecimal.class).single());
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
