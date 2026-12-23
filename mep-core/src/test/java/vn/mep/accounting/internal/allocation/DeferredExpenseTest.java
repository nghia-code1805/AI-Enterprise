package vn.mep.accounting.internal.allocation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Lịch phân bổ đường thẳng theo tháng của thẻ chi phí chờ phân bổ (ADR 0039), số liệu tính tay: 10.000.000 đồng chia 3 tháng, bắt
 * đầu tháng 5/2026 (ngày bất kỳ trong tháng được lùi về ngày đầu tháng): mỗi tháng 3.333.333, tháng cuối nhận phần dư 3.333.334.
 */
class DeferredExpenseTest {

    private static DeferredExpense card(String total, int periods, LocalDate start) {
        return new DeferredExpense(new DeferredExpense.Content(
                "CP-001",
                "Bảo hiểm cháy nổ",
                UUID.randomUUID(),
                "242",
                "6277",
                new BigDecimal(total),
                BigDecimal.ZERO,
                periods,
                start,
                null,
                null));
    }

    @Test
    void theStartIsTheFirstDayOfTheChosenMonth() {
        assertThat(card("10000000", 3, LocalDate.of(2026, 5, 17)).getAllocationStart())
                .isEqualTo(LocalDate.of(2026, 5, 1));
    }

    @Test
    void nothingIsAllocatedBeforeTheStartAndTheLastMonthTakesTheRemainder() {
        DeferredExpense card = card("10000000", 3, LocalDate.of(2026, 5, 1));

        assertThat(card.allocationFor(YearMonth.of(2026, 4))).isEqualByComparingTo("0");
        assertThat(card.allocationFor(YearMonth.of(2026, 5))).isEqualByComparingTo("3333333");
        card.addAllocation(new BigDecimal("3333333"));
        assertThat(card.allocationFor(YearMonth.of(2026, 6))).isEqualByComparingTo("3333333");
        card.addAllocation(new BigDecimal("3333333"));
        assertThat(card.allocationFor(YearMonth.of(2026, 7))).isEqualByComparingTo("3333334");
        card.addAllocation(new BigDecimal("3333334"));
        assertThat(card.getAllocatedAmount()).isEqualByComparingTo("10000000");
        assertThat(card.getRemainingAmount()).isEqualByComparingTo("0");
        assertThat(card.allocationFor(YearMonth.of(2026, 8))).isEqualByComparingTo("0");
    }

    @Test
    void aMissedMonthIsCaughtUpAtTheNextRun() {
        DeferredExpense card = card("10000000", 3, LocalDate.of(2026, 5, 1));

        // Chưa phân bổ tháng 5 và 6: tháng 7 bù đủ cả ba tháng; chạy tháng 6 trước thì bù hai tháng.
        assertThat(card.allocationFor(YearMonth.of(2026, 7))).isEqualByComparingTo("10000000");
        assertThat(card.allocationFor(YearMonth.of(2026, 6))).isEqualByComparingTo("6666666");
    }

    @Test
    void theAllocatedAmountCannotExceedTheTotalNorGoBelowZero() {
        DeferredExpense card = card("1000", 2, LocalDate.of(2026, 5, 1));

        card.addAllocation(new BigDecimal("1000"));
        assertThatThrownBy(() -> card.addAllocation(BigDecimal.ONE)).isInstanceOf(IllegalStateException.class);
        card.removeAllocation(new BigDecimal("1000"));
        assertThatThrownBy(() -> card.removeAllocation(BigDecimal.ONE)).isInstanceOf(IllegalStateException.class);
    }
}
