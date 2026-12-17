package vn.mep.accounting.internal.asset;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;

/**
 * Lịch khấu hao đường thẳng theo tháng (ADR 0038). Số liệu tính tay: nguyên giá 100.000.000, 36 tháng, mức hằng tháng
 * 100.000.000 / 36 = 2.777.777,78 làm tròn HALF_UP thành 2.777.778; sau 35 tháng lũy kế 97.222.230 nên tháng cuối lấy
 * 2.777.770 để tổng đúng nguyên giá.
 */
class DepreciationScheduleTest {

    private static final BigDecimal COST = new BigDecimal("100000000");
    private static final LocalDate START = LocalDate.of(2026, 5, 1);

    @Test
    void depreciationStartsOnTheFirstDayOfTheMonthAfterTheInServiceMonth() {
        assertThat(DepreciationSchedule.startOf(LocalDate.of(2026, 4, 10))).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(DepreciationSchedule.startOf(LocalDate.of(2026, 4, 30))).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(DepreciationSchedule.startOf(LocalDate.of(2026, 12, 31))).isEqualTo(LocalDate.of(2027, 1, 1));
    }

    @Test
    void monthlyAmountIsRoundedHalfUpToWholeDong() {
        assertThat(DepreciationSchedule.monthly(COST, 36)).isEqualByComparingTo("2777778");
        assertThat(DepreciationSchedule.monthly(new BigDecimal("1000"), 3)).isEqualByComparingTo("333");
        assertThat(DepreciationSchedule.monthly(new BigDecimal("1000"), 8)).isEqualByComparingTo("125");
        assertThat(DepreciationSchedule.monthly(new BigDecimal("5"), 2)).isEqualByComparingTo("3");
    }

    @Test
    void accumulatedAfterIsMonthlyTimesMonthsAndTheWholeCostAtTheEnd() {
        assertThat(DepreciationSchedule.accumulatedAfter(COST, 36, 0)).isEqualByComparingTo("0");
        assertThat(DepreciationSchedule.accumulatedAfter(COST, 36, 1)).isEqualByComparingTo("2777778");
        assertThat(DepreciationSchedule.accumulatedAfter(COST, 36, 35)).isEqualByComparingTo("97222230");
        assertThat(DepreciationSchedule.accumulatedAfter(COST, 36, 36)).isEqualByComparingTo(COST);
        assertThat(DepreciationSchedule.accumulatedAfter(COST, 36, 99)).isEqualByComparingTo(COST);
    }

    @Test
    void roundingUpNeverPushesTheScheduleAboveTheCost() {
        // 10 đồng / 3 tháng: mức làm tròn là 3, nhưng lũy kế không vượt nguyên giá 10.
        BigDecimal cost = new BigDecimal("10");
        assertThat(DepreciationSchedule.accumulatedAfter(cost, 3, 2)).isEqualByComparingTo("6");
        assertThat(DepreciationSchedule.accumulatedAfter(cost, 3, 3)).isEqualByComparingTo("10");
        // 5 đồng / 2 tháng: mức 3, tháng đầu 3, tháng cuối phần còn lại 2.
        assertThat(DepreciationSchedule.amountFor(
                        new BigDecimal("5"), BigDecimal.ZERO, 2, START, YearMonth.of(2026, 5)))
                .isEqualByComparingTo("3");
        assertThat(DepreciationSchedule.amountFor(
                        new BigDecimal("5"), new BigDecimal("3"), 2, START, YearMonth.of(2026, 6)))
                .isEqualByComparingTo("2");
    }

    @Test
    void nothingIsDepreciatedBeforeTheStartMonth() {
        assertThat(DepreciationSchedule.amountFor(COST, BigDecimal.ZERO, 36, START, YearMonth.of(2026, 4)))
                .isEqualByComparingTo("0");
        assertThat(DepreciationSchedule.amountFor(COST, BigDecimal.ZERO, 36, START, YearMonth.of(2025, 1)))
                .isEqualByComparingTo("0");
    }

    @Test
    void theStartMonthAndTheFollowingMonthsTakeOneMonthlyAmountEach() {
        BigDecimal may = DepreciationSchedule.amountFor(COST, BigDecimal.ZERO, 36, START, YearMonth.of(2026, 5));
        assertThat(may).isEqualByComparingTo("2777778");
        BigDecimal june = DepreciationSchedule.amountFor(COST, may, 36, START, YearMonth.of(2026, 6));
        assertThat(june).isEqualByComparingTo("2777778");
    }

    @Test
    void aSkippedMonthIsCaughtUpByTheNextRun() {
        // Chưa chạy tháng 5: chạy tháng 6 lấy hai tháng.
        assertThat(DepreciationSchedule.amountFor(COST, BigDecimal.ZERO, 36, START, YearMonth.of(2026, 6)))
                .isEqualByComparingTo("5555556");
    }

    @Test
    void runningTheSameMonthAgainGivesNothing() {
        BigDecimal afterMay = new BigDecimal("2777778");
        assertThat(DepreciationSchedule.amountFor(COST, afterMay, 36, START, YearMonth.of(2026, 5)))
                .isEqualByComparingTo("0");
    }

    @Test
    void theLastMonthTakesTheRemainderSoTheTotalEqualsTheCost() {
        // Tháng khấu hao thứ 36 của thẻ bắt đầu 2026-05 là 2029-04.
        BigDecimal afterThirtyFive = new BigDecimal("97222230");
        assertThat(DepreciationSchedule.amountFor(COST, afterThirtyFive, 36, START, YearMonth.of(2029, 4)))
                .isEqualByComparingTo("2777770");
        assertThat(DepreciationSchedule.amountFor(COST, COST, 36, START, YearMonth.of(2029, 5)))
                .isEqualByComparingTo("0");
    }

    @Test
    void aCardOpenedWithTheScheduledAccumulatedAmountIsNotDepreciatedAgain() {
        // Số dư đầu kỳ khớp lịch: sau 10 tháng (2026-05 đến 2027-02) lũy kế 27.777.780; tháng kế tiếp (2027-03) lấy
        // đúng một tháng.
        BigDecimal opening = new BigDecimal("27777780");
        assertThat(DepreciationSchedule.amountFor(COST, opening, 36, START, YearMonth.of(2027, 2)))
                .isEqualByComparingTo("0");
        assertThat(DepreciationSchedule.amountFor(COST, opening, 36, START, YearMonth.of(2027, 3)))
                .isEqualByComparingTo("2777778");
    }

    @Test
    void aCardAheadOfTheScheduleWaitsUntilTheScheduleCatchesUp() {
        // Hao mòn đầu kỳ đã vượt lịch: không âm, chờ lịch đuổi kịp.
        assertThat(DepreciationSchedule.amountFor(COST, new BigDecimal("10000000"), 36, START, YearMonth.of(2026, 6)))
                .isEqualByComparingTo("0");
    }
}
