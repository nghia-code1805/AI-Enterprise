package vn.mep.manufacturing.internal.mrp;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.manufacturing.internal.mrp.MrpCalculator.BomVersion;
import vn.mep.manufacturing.internal.mrp.MrpCalculator.Demand;
import vn.mep.manufacturing.internal.mrp.MrpCalculator.DemandSource;
import vn.mep.manufacturing.internal.mrp.MrpCalculator.Material;
import vn.mep.manufacturing.internal.mrp.MrpCalculator.Planning;
import vn.mep.manufacturing.internal.mrp.MrpCalculator.Suggested;
import vn.mep.manufacturing.internal.mrp.MrpCalculator.Supply;
import vn.mep.manufacturing.internal.planning.ProcurementType;

/** Bộ tính MRP (thiết kế GĐ 3 mục 7, ADR 0053). Ví dụ hai cấp tính tay ở {@code docs/phases/gd3/data/README.md}, mục MRP. */
class MrpCalculatorTest {

    private static final LocalDate FROM = LocalDate.of(2026, 6, 15);
    private static final LocalDate TO = LocalDate.of(2026, 7, 31);

    private final Map<UUID, String> names = new HashMap<>();
    private final Map<UUID, BigDecimal> stock = new HashMap<>();
    private final List<Demand> demands = new ArrayList<>();
    private final List<Supply> supplies = new ArrayList<>();
    private final Map<UUID, Planning> plannings = new HashMap<>();
    private final Map<UUID, List<BomVersion>> boms = new HashMap<>();

    private final UUID chair = item("G");
    private final UUID frame = item("KG");
    private final UUID wood = item("GO");
    private final UUID screw = item("VIT");

    @Test
    void theTwoLevelExampleMatchesTheHandCalculation() {
        stock.put(chair, new BigDecimal("20"));
        stock.put(frame, new BigDecimal("30"));
        stock.put(wood, new BigDecimal("100"));
        plannings.put(chair, planning(ProcurementType.MAKE, 5, "10", null));
        plannings.put(frame, planning(ProcurementType.MAKE, 4, "0", "50"));
        plannings.put(wood, planning(ProcurementType.BUY, 10, "50", "100"));
        bom(chair, "2026-01-01", "1", material(frame, "1", "0"), material(screw, "8", "5"), material(wood, "2", "0"));
        bom(frame, "2026-01-01", "2", material(wood, "10", "0"));
        plan(chair, "2026-06-30", "100");
        supplies.add(new Supply(wood, LocalDate.of(2026, 6, 20), new BigDecimal("200")));

        assertThat(run())
                .containsExactly(
                        "MAKE KG 100 2026-06-21>2026-06-25 kế hoạch 0 lệnh 0 cấp trên 90",
                        "MAKE G 90 2026-06-25>2026-06-30 kế hoạch 100 lệnh 0 cấp trên 0",
                        "BUY GO 300 2026-06-11>2026-06-21 trễ kế hoạch 0 lệnh 0 cấp trên 500",
                        "BUY GO 200 2026-06-15>2026-06-25 kế hoạch 0 lệnh 0 cấp trên 180",
                        "BUY VIT 756 2026-06-25>2026-06-25 kế hoạch 0 lệnh 0 cấp trên 756");
    }

    @Test
    void enoughStockAndIncomingGoodsSuggestNothing() {
        stock.put(wood, new BigDecimal("40"));
        supplies.add(new Supply(wood, null, new BigDecimal("10")));
        supplies.add(new Supply(wood, LocalDate.of(2026, 5, 1), new BigDecimal("50")));
        plan(wood, "2026-06-20", "100");

        assertThat(run()).isEmpty();
    }

    @Test
    void goodsArrivingAfterTheNeedDateDoNotCoverIt() {
        supplies.add(new Supply(wood, LocalDate.of(2026, 6, 21), new BigDecimal("100")));
        plan(wood, "2026-06-20", "100");
        plan(wood, "2026-06-25", "100");

        assertThat(run())
                .as("hàng về ngày 21 vẫn dùng cho nhu cầu ngày 25")
                .containsExactly("BUY GO 100 2026-06-20>2026-06-20 kế hoạch 100 lệnh 0 cấp trên 0");
    }

    @Test
    void datesOutsideTheRangeAreHandledBySource() {
        plan(wood, "2026-06-14", "7");
        plan(wood, "2026-08-01", "9");
        demands.add(new Demand(wood, LocalDate.of(2026, 6, 1), new BigDecimal("5"), DemandSource.ORDER));
        demands.add(new Demand(wood, LocalDate.of(2026, 8, 1), new BigDecimal("6"), DemandSource.ORDER));

        assertThat(run())
                .as("lệnh quá hạn vẫn cần vật tư ngay; kế hoạch cũ và mọi thứ sau ngày cuối thì bỏ")
                .containsExactly("BUY GO 5 2026-06-15>2026-06-15 kế hoạch 0 lệnh 5 cấp trên 0");
    }

    @Test
    void stockBelowTheSafetyLevelIsRefilledEvenWithoutDemand() {
        stock.put(wood, new BigDecimal("30"));
        plannings.put(wood, planning(ProcurementType.BUY, 0, "50", "15"));

        assertThat(run()).containsExactly("BUY GO 30 2026-06-15>2026-06-15 kế hoạch 0 lệnh 0 cấp trên 0");
    }

    @Test
    void theBomEffectiveAtTheStartDateIsExploded() {
        plannings.put(chair, planning(ProcurementType.MAKE, 5, "0", null));
        bom(chair, "2026-01-01", "1", material(wood, "2", "0"));
        bom(chair, "2026-06-20", "1", material(wood, "3", "0"));
        plan(chair, "2026-06-24", "10");
        plan(chair, "2026-06-25", "10");

        assertThat(run())
                .contains(
                        "BUY GO 20 2026-06-19>2026-06-19 kế hoạch 0 lệnh 0 cấp trên 20",
                        "BUY GO 30 2026-06-20>2026-06-20 kế hoạch 0 lệnh 0 cấp trên 30");
    }

    @Test
    void materialOfALateOrderIsNeededToday() {
        plannings.put(chair, planning(ProcurementType.MAKE, 30, "0", null));
        bom(chair, "2026-01-01", "1", material(wood, "1", "0"));
        plan(chair, "2026-06-20", "4");

        assertThat(run())
                .containsExactly(
                        "MAKE G 4 2026-05-21>2026-06-20 trễ kế hoạch 4 lệnh 0 cấp trên 0",
                        "BUY GO 4 2026-06-15>2026-06-15 kế hoạch 0 lệnh 0 cấp trên 4");
    }

    @Test
    void aMadeItemWithoutAnEffectiveBomIsSuggestedAndReportedOnce() {
        plannings.put(chair, planning(ProcurementType.MAKE, 0, "0", null));
        plan(chair, "2026-06-20", "4");
        plan(chair, "2026-06-21", "4");

        MrpCalculator.Result result = calculate();
        assertThat(result.suggestions()).hasSize(2);
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.itemId()).isEqualTo(chair);
            assertThat(issue.message()).contains("chưa có BOM hiệu lực");
        });
    }

    @Test
    void brokenDataBecomesIssuesInsteadOfFailingTheRun() {
        bom(chair, "2026-01-01", "1", material(frame, "1", "0"));
        bom(frame, "2026-01-01", "1", material(chair, "1", "0"));
        plan(chair, "2026-06-20", "4");
        plan(wood, "2026-06-20", "4");
        plannings.put(screw, planning(ProcurementType.BUY, 0, "900000000000000", null));
        plan(screw, "2026-06-15", "900000000000000");

        MrpCalculator.Result result = calculate();
        assertThat(result.issues())
                .extracting(issue -> names.get(issue.itemId()))
                .containsExactlyInAnyOrder("G", "KG", "VIT");
        assertThat(result.suggestions())
                .as("mặt hàng lành vẫn được tính")
                .extracting(line -> names.get(line.itemId()))
                .contains("GO");
    }

    private UUID item(String name) {
        UUID id = UUID.randomUUID();
        names.put(id, name);
        return id;
    }

    private static Planning planning(ProcurementType kind, int leadTime, String safety, @Nullable String lot) {
        return new Planning(kind, leadTime, new BigDecimal(safety), lot == null ? null : new BigDecimal(lot));
    }

    private static Material material(UUID item, String quantity, String scrap) {
        return new Material(item, new BigDecimal(quantity), new BigDecimal(scrap));
    }

    private void bom(UUID item, String from, String output, Material... materials) {
        boms.computeIfAbsent(item, key -> new ArrayList<>())
                .add(new BomVersion(LocalDate.parse(from), new BigDecimal(output), List.of(materials)));
    }

    private void plan(UUID item, String date, String quantity) {
        demands.add(new Demand(item, LocalDate.parse(date), new BigDecimal(quantity), DemandSource.PLAN));
    }

    private MrpCalculator.Result calculate() {
        return MrpCalculator.calculate(new MrpCalculator.Input(FROM, TO, stock, demands, supplies, plannings, boms));
    }

    private List<String> run() {
        MrpCalculator.Result result = calculate();
        assertThat(result.issues()).isEmpty();
        return result.suggestions().stream().map(this::describe).toList();
    }

    private String describe(Suggested line) {
        return line.kind() + " " + names.get(line.itemId()) + " " + plain(line.quantity()) + " " + line.startDate()
                + ">" + line.needDate() + (line.late() ? " trễ" : "") + " kế hoạch " + plain(line.planDemand())
                + " lệnh " + plain(line.orderDemand()) + " cấp trên " + plain(line.dependentDemand());
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
