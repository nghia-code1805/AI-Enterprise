package vn.mep.accounting.internal.costing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.accounting.internal.costing.Costing.Exclusion;
import vn.mep.accounting.internal.costing.Costing.LedgerCost;
import vn.mep.accounting.internal.costing.Costing.OrderInput;
import vn.mep.accounting.internal.costing.Costing.Parts;
import vn.mep.accounting.internal.costing.Costing.Result;
import vn.mep.accounting.internal.costing.Costing.Sheet;
import vn.mep.accounting.internal.costing.Costing.Variance;
import vn.mep.accounting.internal.costing.Costing.VarianceTarget;
import vn.mep.accounting.internal.costing.Costing.WipOverride;
import vn.mep.inventory.InventoryApi.ClosingStock;
import vn.mep.inventory.InventoryApi.Issued;
import vn.mep.inventory.InventoryApi.ProductionFlow;
import vn.mep.manufacturing.ProductionActivity;
import vn.mep.manufacturing.ProductionOrderInfo;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.Shares;

/**
 * Bộ tính giá thành (mục 7, thiết kế GĐ 3 mục 9). Số mong đợi tính tay: ví dụ mục 9.9 và bộ số liệu cổng
 * {@code docs/phases/gd3/data/README.md}. Test đỏ thì đối chiếu lại số tính tay, không sửa số cho khớp chương trình.
 */
class CostingTest {

    private static final UUID NM = id(1);
    private static final UUID PX1 = id(2);
    private static final UUID PX2 = id(3);
    private static final UUID L1 = id(11);
    private static final UUID L2 = id(12);
    private static final UUID L3 = id(13);
    private static final UUID CHAIR = id(21);
    private static final UUID FRAME = id(22);
    private static final UUID CHAIR_2 = id(23);
    private static final UUID STORE = id(31);
    private static final UUID SHOP = id(32);

    private static final Map<UUID, Set<UUID>> UNITS =
            Map.of(NM, Set.of(NM, PX1, PX2), PX1, Set.of(PX1), PX2, Set.of(PX2));

    // ---- ví dụ tính tay ----

    @Test
    void theOrderOfSectionSevenCostsOneHundredSixtyThousandAChair() {
        Result result = new Case()
                .order(new Making(L1, "LSX-1", PX1, CHAIR)
                        .received("500", "77500000")
                        .wip("50"))
                .cost("621", PX1, L1, "60000000")
                .cost("622", PX1, L1, "15000000")
                .cost("6271", PX1, L1, "10000000")
                .override(new WipOverride(L1, null, dec("5000000")))
                .flow(new ProductionFlow(
                        CHAIR,
                        List.of(new ClosingStock(STORE, NM, false, dec("300"))),
                        List.of(new Issued(null, dec("200")))))
                .run();

        assertThat(result.problems()).isEmpty();
        Sheet sheet = only(result);
        assertThat(sheet.totalCost()).isEqualByComparingTo("80000000");
        assertThat(sheet.unitCost()).isEqualByComparingTo("160000");
        assertThat(sheet.variance()).isEqualByComparingTo("2500000");
        assertThat(amounts(result, VarianceTarget.STOCK)).containsExactly("1500000");
        assertThat(amounts(result, VarianceTarget.COGS)).containsExactly("1000000");
    }

    /** Tháng 1 của bộ số liệu cổng: chia 622 theo tiền khoán, 627 theo giờ công, hai cấp bán thành phẩm. */
    @Test
    void theGateMonthMatchesTheHandCalculation() {
        Result result = january().run();

        assertThat(result.problems()).isEmpty();
        assertThat(result.excluded()).isEqualByComparingTo("800000");
        assertThat(allocated(result, "6271", L2)).isEqualByComparingTo("1183673");
        assertThat(allocated(result, "6271", L3)).isEqualByComparingTo("1716327");
        assertThat(allocated(result, "6277", L1)).isEqualByComparingTo("5000000");
        assertThat(allocated(result, "6277", L2)).isEqualByComparingTo("816327");
        assertThat(allocated(result, "6277", L3)).isEqualByComparingTo("1183673");
        assertThat(allocated(result, "622", L2)).isEqualByComparingTo("3000000");
        assertThat(allocated(result, "622", L3)).isEqualByComparingTo("4000000");

        Sheet frame = sheet(result, L2);
        assertThat(frame.level()).isZero();
        assertThat(frame.totalCost()).isEqualByComparingTo("25000000");
        assertThat(frame.unitCost()).isEqualByComparingTo("250000");
        assertThat(frame.variance()).isEqualByComparingTo("1000000");

        Sheet chair = sheet(result, L1);
        assertThat(chair.totalCost()).isEqualByComparingTo("80000000");
        assertThat(chair.unitCost()).isEqualByComparingTo("160000");

        Sheet second = sheet(result, L3);
        assertThat(second.level()).as("dùng khung của L2").isEqualTo(1);
        assertThat(second.varianceIn()).isEqualByComparingTo("800000");
        assertThat(second.closingMaterial()).as("26.800.000 × 20/80").isEqualByComparingTo("6700000");
        assertThat(second.totalCost()).isEqualByComparingTo("27000000");
        assertThat(second.unitCost()).isEqualByComparingTo("450000");
        assertThat(second.variance()).isEqualByComparingTo("4260000");

        assertThat(result.variances())
                .filteredOn(part -> part.itemId().equals(CHAIR) && part.target() == VarianceTarget.STOCK)
                .extracting(part -> part.amount().toPlainString())
                .containsExactly("1000000", "500000");
        assertThat(result.variances())
                .filteredOn(part -> part.itemId().equals(FRAME))
                .extracting(Variance::target, part -> part.amount().toPlainString())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(VarianceTarget.STOCK, "200000"),
                        org.assertj.core.groups.Tuple.tuple(VarianceTarget.ORDER, "800000"));
        assertBalanced(result);
    }

    /** Tháng 2: dở dang đầu tháng, chênh lệch âm chia cho hai kho, tồn nhiều hơn số nhập. */
    @Test
    void theSecondGateMonthConsumesOpeningWorkInProgress() {
        Result result = new Case()
                .order(new Making(L1, "LSX-1", PX1, CHAIR)
                        .closed()
                        .opening("5000000")
                        .hours("90")
                        .received("50", "7750000"))
                .order(new Making(L3, "LSX-3", PX2, CHAIR_2)
                        .closed()
                        .opening("6700000")
                        .hours("50")
                        .received("20", "7780000"))
                .cost("622", PX1, null, "1600000")
                .cost("622", PX2, null, "1000000")
                .cost("6277", NM, null, "1400000")
                .flow(new ProductionFlow(
                        CHAIR,
                        List.of(
                                new ClosingStock(SHOP, NM, false, dec("250")),
                                new ClosingStock(STORE, NM, false, dec("30"))),
                        List.of(new Issued(null, dec("70")))))
                .flow(new ProductionFlow(CHAIR_2, List.of(new ClosingStock(SHOP, NM, false, dec("80"))), List.of()))
                .run();

        assertThat(result.problems()).isEmpty();
        assertThat(sheet(result, L1).unitCost()).isEqualByComparingTo("150000");
        assertThat(sheet(result, L1).variance()).isEqualByComparingTo("-250000");
        assertThat(sheet(result, L3).unitCost()).isEqualByComparingTo("410000");
        assertThat(sheet(result, L3).variance()).isEqualByComparingTo("420000");
        assertThat(result.variances())
                .filteredOn(part -> part.itemId().equals(CHAIR))
                .extracting(part -> part.amount().toPlainString())
                .containsExactly("-223214", "-26786");
        assertBalanced(result);
    }

    @Test
    void threeLevelsPassTheVarianceUpwards() {
        UUID board = id(24);
        Result result = new Case()
                .order(new Making(L1, "LSX-1", PX1, board).closed().received("10", "900"))
                .order(new Making(L2, "LSX-2", PX1, FRAME).closed().received("10", "2000"))
                .order(new Making(L3, "LSX-3", PX1, CHAIR).closed().received("10", "3000"))
                .cost("621", PX1, L1, "1000")
                .cost("621", PX1, L2, "2000")
                .cost("621", PX1, L3, "3000")
                .flow(new ProductionFlow(board, List.of(), List.of(new Issued(L2, dec("10")))))
                .flow(new ProductionFlow(FRAME, List.of(), List.of(new Issued(L3, dec("10")))))
                .flow(new ProductionFlow(CHAIR, List.of(), List.of(new Issued(null, dec("10")))))
                .run();

        assertThat(result.problems()).isEmpty();
        assertThat(result.sheets()).extracting(Sheet::level).containsExactly(0, 1, 2);
        assertThat(sheet(result, L2).varianceIn()).isEqualByComparingTo("100");
        assertThat(sheet(result, L3).varianceIn()).isEqualByComparingTo("100");
        assertThat(sheet(result, L3).totalCost()).isEqualByComparingTo("3100");
        assertThat(amounts(result, VarianceTarget.COGS)).containsExactly("100");
        assertBalanced(result);
    }

    // ---- dở dang ----

    @Test
    void equivalentUnitsKeepLaborAndOverheadInProgressToo() {
        Case base = new Case()
                .order(new Making(L1, "LSX-1", PX1, CHAIR)
                        .received("60", "0")
                        .wip("20")
                        .equivalent("15"))
                .cost("621", PX1, L1, "8000")
                .cost("622", PX1, L1, "1500")
                .cost("6271", PX1, L1, "750");

        Sheet byMaterial = only(base.run());
        assertThat(byMaterial.closing()).isEqualTo(new Parts(dec("2000"), dec("0"), dec("0")));
        assertThat(byMaterial.totalCost()).isEqualByComparingTo("8250");

        Sheet byUnits = only(base.method(WipMethod.EQUIVALENT_UNITS).run());
        assertThat(byUnits.closing())
                .as("nhân công, chung nhân 15/75")
                .isEqualTo(new Parts(dec("2000"), dec("300"), dec("150")));
        assertThat(byUnits.totalCost()).isEqualByComparingTo("7800");
    }

    @Test
    void anEnteredQuantityScalesTheEquivalentQuantity() {
        Sheet sheet = only(new Case()
                .method(WipMethod.EQUIVALENT_UNITS)
                .order(new Making(L1, "LSX-1", PX1, CHAIR)
                        .received("60", "0")
                        .wip("20")
                        .equivalent("15"))
                .cost("621", PX1, L1, "7000")
                .cost("622", PX1, L1, "6750")
                .override(new WipOverride(L1, dec("10"), null))
                .run());

        assertThat(sheet.wipQuantity()).isEqualByComparingTo("10");
        assertThat(sheet.equivalentQuantity()).isEqualByComparingTo("7.5");
        assertThat(sheet.closingMaterial()).isEqualByComparingTo("1000");
        assertThat(sheet.closingLabor()).isEqualByComparingTo("750");
    }

    @Test
    void anOpenOrderWithoutReceiptKeepsEveryCostInProgress() {
        Result result = new Case()
                .order(new Making(L1, "LSX-1", PX1, CHAIR).opening("100").scrap("30"))
                .cost("621", PX1, L1, "500")
                .cost("622", PX1, L1, "70")
                .run();

        assertThat(result.problems()).isEmpty();
        Sheet sheet = only(result);
        assertThat(sheet.closing()).isEqualTo(new Parts(dec("570"), dec("70"), dec("0")));
        assertThat(sheet.totalCost()).isZero();
        assertThat(sheet.unitCost()).isNull();
        assertThat(result.variances()).isEmpty();
    }

    @Test
    void workInProgressCountsWhatPassedAnOperationAndWasNeitherRejectedNorReceived() {
        ProductionOrderInfo order =
                new ProductionOrderInfo(L1, "LSX-1", LocalDate.EPOCH, PX1, CHAIR, dec("600"), true, null);
        ProductionActivity activity = new ProductionActivity(
                order,
                false,
                dec("0"),
                dec("0"),
                dec("0"),
                List.of(
                        new ProductionActivity.Operation(id(41), 10, dec("1"), dec("550"), dec("50")),
                        new ProductionActivity.Operation(id(42), 20, dec("3"), dec("520"), dec("10"))),
                dec("500"),
                dec("500"),
                dec("5"),
                dec("0"),
                dec("0"));

        WorkInProgress wip = WorkInProgress.of(activity);

        assertThat(wip.quantity()).as("550 − 10 − 500 − 5").isEqualByComparingTo("35");
        assertThat(wip.equivalent()).as("1/4 × 35 + 3/4 × 15").isEqualByComparingTo("20");
    }

    // ---- phần vượt mức và số liệu sai ----

    @Test
    void aClosedOrderWithNoReceiptMustBeExcludedEntirely() {
        Case scrapped = new Case()
                .order(new Making(L1, "LSX-1", PX1, CHAIR).closed().opening("100"))
                .cost("621", PX1, L1, "500");
        assertThat(scrapped.run().problems()).singleElement().satisfies(problem -> {
            assertThat(problem.field()).isEqualTo("exclusions");
            assertThat(problem.message()).contains("LSX-1", "600", "154: 100", "621: 500");
        });

        Result excluded = scrapped.exclude(new Exclusion(L1, null, "154", dec("100")))
                .exclude(new Exclusion(L1, null, "621", dec("500")))
                .run();
        assertThat(excluded.problems()).isEmpty();
        assertThat(excluded.excluded()).isEqualByComparingTo("600");
        assertThat(only(excluded).closing().total()).isZero();
        assertThat(only(excluded).excluded()).isEqualByComparingTo("600");
    }

    /** Phần vượt mức chỉ nhận số dương nên số âm phải chỉ đường khác. */
    @Test
    void aClosedOrderWithANegativeRemainderPointsToAJournalVoucher() {
        Result result = new Case()
                .order(new Making(L1, "LSX-1", PX1, CHAIR).closed())
                .cost("621", PX1, L1, "-100")
                .run();

        assertThat(result.problems())
                .extracting(FieldViolation::message)
                .anyMatch(message -> message.contains("còn chi phí -100") && message.contains("phiếu kế toán"));
    }

    @Test
    void anExclusionMayAlsoTakeTheVarianceOfUsedSemiFinishedGoods() {
        Case scrapped = new Case()
                .order(new Making(L1, "LSX-1", PX1, FRAME).closed().received("10", "900"))
                .order(new Making(L2, "LSX-2", PX1, CHAIR).closed())
                .cost("621", PX1, L1, "1000")
                .cost("621", PX1, L2, "900")
                .flow(new ProductionFlow(FRAME, List.of(), List.of(new Issued(L2, dec("10")))));

        Result excluded =
                scrapped.exclude(new Exclusion(L2, null, "621", dec("1000"))).run();
        assertThat(excluded.problems()).isEmpty();
        assertThat(excluded.excluded()).isEqualByComparingTo("1000");

        assertThat(scrapped.exclude(new Exclusion(L2, null, "621", dec("1")))
                        .run()
                        .problems())
                .as("hai dòng cộng lại vượt chi phí")
                .isNotEmpty();
    }

    @Test
    void impossibleFiguresAreReportedTogether() {
        Result result = new Case()
                .order(new Making(L1, "LSX-1", PX1, CHAIR).received("10", "0").wip("5"))
                .order(new Making(L2, "LSX-2", PX2, FRAME).closed().received("10", "0"))
                .cost("621", PX1, L1, "1000")
                .cost("621", PX1, null, "40")
                .cost("6271", PX2, null, "50")
                .exclude(new Exclusion(L1, null, "621", dec("1001")))
                .exclude(new Exclusion(null, PX1, "6278", dec("1")))
                .override(new WipOverride(L2, dec("1"), null))
                .override(new WipOverride(L1, null, dec("2000")))
                .run();

        assertThat(result.problems())
                .extracting(problem -> problem.field())
                .contains(
                        "exclusions[0].amount",
                        "exclusions[1].amount",
                        "wipOverrides[0].productionOrderId",
                        "wipOverrides",
                        "costs");
        assertThat(result.problems())
                .extracting(problem -> problem.message())
                .anyMatch(message -> message.contains("621") && message.contains("không ghi cho lệnh nào"))
                .anyMatch(message -> message.contains("LABOR_HOURS"));
    }

    @Test
    void ordersFeedingEachOtherAreRejectedInsteadOfLooping() {
        Result result = new Case()
                .order(new Making(L1, "LSX-1", PX1, FRAME).received("1", "0"))
                .order(new Making(L2, "LSX-2", PX1, CHAIR).received("1", "0"))
                .cost("621", PX1, L1, "10")
                .cost("621", PX1, L2, "10")
                .flow(new ProductionFlow(FRAME, List.of(), List.of(new Issued(L2, dec("1")))))
                .flow(new ProductionFlow(CHAIR, List.of(), List.of(new Issued(L1, dec("1")))))
                .run();

        assertThat(result.problems()).anyMatch(problem -> problem.message().contains("vòng"));
    }

    // ---- chia hết từng đồng ----

    @Test
    void sharesAlwaysAddUpToTheAmount() {
        assertThat(Shares.split(dec("100"), List.of(dec("1"), dec("1"), dec("1"))))
                .extracting(BigDecimal::toPlainString)
                .containsExactly("34", "33", "33");
        assertThat(Shares.split(dec("-100"), List.of(dec("1"), dec("1"), dec("1"))))
                .extracting(BigDecimal::toPlainString)
                .containsExactly("-34", "-33", "-33");
        Random random = new Random(7);
        for (int round = 0; round < 500; round++) {
            List<BigDecimal> weights = new ArrayList<>();
            for (int i = 0; i <= random.nextInt(8); i++) {
                weights.add(BigDecimal.valueOf(1 + random.nextInt(1_000_000), 4));
            }
            BigDecimal amount = BigDecimal.valueOf(random.nextInt(2_000_000) - 1_000_000);
            assertThat(sum(Shares.split(amount, weights))).isEqualByComparingTo(amount);
        }
    }

    @Test
    void theResultDoesNotDependOnTheOrderOfTheInput() {
        Case forward = january();
        Case backward = january();
        Collections.reverse(backward.orders);
        Collections.reverse(backward.costs);
        Collections.reverse(backward.flows);

        Result expected = forward.run();
        Result actual = backward.run();

        assertThat(actual.sheets()).isEqualTo(expected.sheets());
        assertThat(actual.allocations()).isEqualTo(expected.allocations());
        assertThat(actual.variances()).containsExactlyInAnyOrderElementsOf(expected.variances());
    }

    // ---- dựng dữ liệu ----

    private static Case january() {
        Map<Costing.BasisKey, AllocationBasis> bases = new HashMap<>();
        bases.put(new Costing.BasisKey(PX2, CostElement.LABOR), AllocationBasis.PIECEWORK);
        return new Case()
                .bases(bases)
                .order(new Making(L1, "LSX-1", PX1, CHAIR)
                        .hours("490")
                        .received("500", "77500000")
                        .wip("50"))
                .order(new Making(L2, "LSX-2", PX2, FRAME)
                        .closed()
                        .hours("80")
                        .piecework("2700000")
                        .received("100", "24000000")
                        .scrap("500000"))
                .order(new Making(L3, "LSX-3", PX2, CHAIR_2)
                        .hours("116")
                        .piecework("3600000")
                        .received("60", "22740000")
                        .wip("20"))
                .cost("621", PX1, L1, "60000000")
                .cost("621", PX2, L2, "20500000")
                .cost("621", PX2, L3, "26000000")
                .cost("622", PX1, null, "15000000")
                .cost("622", PX2, null, "7000000")
                .cost("6271", PX1, null, "5000000")
                .cost("6271", PX2, null, "2900000")
                .cost("6277", NM, null, "7000000")
                .cost("6278", PX1, null, "800000")
                .exclude(new Exclusion(null, PX1, "6278", dec("800000")))
                .override(new WipOverride(L1, null, dec("5000000")))
                .flow(new ProductionFlow(
                        CHAIR,
                        List.of(
                                new ClosingStock(SHOP, NM, false, dec("200")),
                                new ClosingStock(STORE, NM, false, dec("100"))),
                        List.of(new Issued(null, dec("200")))))
                .flow(new ProductionFlow(
                        FRAME,
                        List.of(new ClosingStock(STORE, NM, false, dec("20"))),
                        List.of(new Issued(L3, dec("80")))))
                .flow(new ProductionFlow(CHAIR_2, List.of(new ClosingStock(SHOP, NM, false, dec("60"))), List.of()));
    }

    /** Một lệnh, mặc định đang mở, chưa có gì. */
    private static final class Making {

        private final UUID orderId;
        private final String docNo;
        private final UUID workshop;
        private final UUID item;
        private boolean closed;
        private Parts opening = Parts.ZERO;
        private BigDecimal hours = BigDecimal.ZERO;
        private BigDecimal piecework = BigDecimal.ZERO;
        private BigDecimal received = BigDecimal.ZERO;
        private BigDecimal receivedAmount = BigDecimal.ZERO;
        private BigDecimal scrap = BigDecimal.ZERO;
        private BigDecimal wip = BigDecimal.ZERO;
        private @Nullable BigDecimal equivalent;

        private Making(UUID orderId, String docNo, UUID workshop, UUID item) {
            this.orderId = orderId;
            this.docNo = docNo;
            this.workshop = workshop;
            this.item = item;
        }

        private Making closed() {
            closed = true;
            return this;
        }

        private Making opening(String material) {
            opening = new Parts(dec(material), BigDecimal.ZERO, BigDecimal.ZERO);
            return this;
        }

        private Making hours(String value) {
            hours = dec(value);
            return this;
        }

        private Making piecework(String value) {
            piecework = dec(value);
            return this;
        }

        private Making received(String quantity, String amount) {
            received = dec(quantity);
            receivedAmount = dec(amount);
            return this;
        }

        private Making scrap(String value) {
            scrap = dec(value);
            return this;
        }

        private Making wip(String value) {
            wip = dec(value);
            return this;
        }

        private Making equivalent(String value) {
            equivalent = dec(value);
            return this;
        }

        private OrderInput input() {
            return new OrderInput(
                    orderId,
                    docNo,
                    workshop,
                    item,
                    closed,
                    "154",
                    opening,
                    hours,
                    BigDecimal.ZERO,
                    piecework,
                    received,
                    receivedAmount,
                    scrap,
                    new WorkInProgress(wip, equivalent == null ? wip : equivalent));
        }
    }

    private static final class Case {

        private WipMethod method = WipMethod.MATERIAL;
        private Map<Costing.BasisKey, AllocationBasis> bases = Map.of();
        private final List<OrderInput> orders = new ArrayList<>();
        private final List<LedgerCost> costs = new ArrayList<>();
        private final List<Exclusion> exclusions = new ArrayList<>();
        private final List<WipOverride> overrides = new ArrayList<>();
        private final List<ProductionFlow> flows = new ArrayList<>();

        private Case method(WipMethod value) {
            method = value;
            return this;
        }

        private Case bases(Map<Costing.BasisKey, AllocationBasis> value) {
            bases = value;
            return this;
        }

        private Case order(Making making) {
            orders.add(making.input());
            return this;
        }

        private Case cost(String account, UUID unit, @Nullable UUID order, String amount) {
            costs.add(new LedgerCost(account, unit, order, dec(amount)));
            return this;
        }

        private Case exclude(Exclusion exclusion) {
            exclusions.add(exclusion);
            return this;
        }

        private Case override(WipOverride override) {
            overrides.add(override);
            return this;
        }

        private Case flow(ProductionFlow flow) {
            flows.add(flow);
            return this;
        }

        private Result run() {
            return Costing.calculate(
                    new Costing.Input(method, "621", orders, costs, bases, UNITS, exclusions, overrides, flows));
        }
    }

    /** Chi phí vào bằng chi phí ra: từng lệnh, và tổng chênh lệch bằng tổng các phần chia. */
    private static void assertBalanced(Result result) {
        for (Sheet sheet : result.sheets()) {
            BigDecimal in = sum(Arrays.asList(
                    sheet.openingMaterial(),
                    sheet.openingLabor(),
                    sheet.openingOverhead(),
                    sheet.materialCost(),
                    sheet.varianceIn(),
                    sheet.laborCost(),
                    sheet.overheadCost()));
            BigDecimal out =
                    sum(List.of(sheet.excluded(), sheet.scrap(), sheet.closing().total(), sheet.totalCost()));
            assertThat(in).isEqualByComparingTo(out);
            BigDecimal settled = settled(result, part -> sheet.orderId().equals(part.toOrderId()));
            BigDecimal takenFromOpening = settled(
                    result,
                    part -> part.accountCode().startsWith("154")
                            && sheet.orderId().equals(part.orderId()));
            assertThat(sum(List.of(sheet.openingMaterial(), sheet.openingLabor(), sheet.openingOverhead(), settled)))
                    .as("154 của lệnh sau bút toán đúng bằng dở dang cuối")
                    .isEqualByComparingTo(sum(List.of(
                            takenFromOpening,
                            sheet.scrap(),
                            sheet.totalCost(),
                            sheet.closing().total())));
        }
        assertThat(settled(result, part -> part.toOrderId() == null)).isEqualByComparingTo(result.excluded());
        assertThat(sum(result.variances().stream().map(Variance::amount).toList()))
                .isEqualByComparingTo(
                        sum(result.sheets().stream().map(Sheet::variance).toList()));
    }

    private static BigDecimal settled(Result result, Predicate<Costing.Settlement> which) {
        return sum(result.settlements().stream()
                .filter(which)
                .map(Costing.Settlement::amount)
                .toList());
    }

    private static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Sheet only(Result result) {
        assertThat(result.sheets()).hasSize(1);
        return result.sheets().getFirst();
    }

    private static Sheet sheet(Result result, UUID order) {
        return result.sheets().stream()
                .filter(sheet -> sheet.orderId().equals(order))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> amounts(Result result, VarianceTarget target) {
        return result.variances().stream()
                .filter(part -> part.target() == target)
                .map(part -> part.amount().toPlainString())
                .toList();
    }

    private static BigDecimal allocated(Result result, String account, UUID order) {
        return sum(result.allocations().stream()
                .filter(part ->
                        part.accountCode().equals(account) && part.orderId().equals(order))
                .map(Costing.Allocation::amount)
                .toList());
    }

    private static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }

    private static UUID id(int n) {
        return new UUID(0, n);
    }
}
