package vn.mep.accounting.internal.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Thẻ TSCĐ nhập số dư đầu kỳ (ADR 0045): hao mòn của hệ thống cũ là mốc, lịch chia đều phần còn lại cho số tháng còn lại từ tháng
 * chuyển đổi. Số liệu tính tay: nguyên giá 600.000.000, đã hao mòn 150.000.000, còn 45 tháng: (600 − 150) / 45 = 10.000.000 mỗi
 * tháng, tháng đầu là tháng chuyển đổi 01/2026, tháng cuối 09/2029.
 */
class OpeningFixedAssetTest {

    private static final LocalDate CONVERSION = LocalDate.of(2026, 1, 1);

    private static FixedAsset card(String accumulated, int remainingMonths) {
        return FixedAsset.opening(
                new FixedAsset.Content(
                        "TS-001",
                        "Máy cưa CNC",
                        UUID.randomUUID(),
                        "2112",
                        "2141",
                        "6274",
                        new BigDecimal("600000000"),
                        new BigDecimal(accumulated),
                        remainingMonths,
                        LocalDate.of(2024, 4, 10),
                        null,
                        null),
                CONVERSION);
    }

    @Test
    void remainingCostIsSpreadOverRemainingMonthsFromTheConversionMonth() {
        FixedAsset asset = card("150000000", 45);

        assertThat(asset.getDepreciationStart()).isEqualTo(CONVERSION);
        assertThat(asset.getOpeningAccumulated()).isEqualByComparingTo("150000000");
        assertThat(asset.depreciationFor(YearMonth.of(2025, 12))).isEqualByComparingTo("0");
        assertThat(asset.depreciationFor(YearMonth.of(2026, 1))).isEqualByComparingTo("10000000");

        asset.addDepreciation(new BigDecimal("10000000"));
        assertThat(asset.depreciationFor(YearMonth.of(2026, 2))).isEqualByComparingTo("10000000");
        // Bỏ sót tháng 02 thì tháng 03 bù cả hai tháng, như thẻ ghi tăng.
        assertThat(asset.depreciationFor(YearMonth.of(2026, 3))).isEqualByComparingTo("20000000");
        // Hết 45 tháng thì cả phần còn lại, không quá nguyên giá.
        assertThat(asset.depreciationFor(YearMonth.of(2029, 12))).isEqualByComparingTo("440000000");
    }

    @Test
    void fullyDepreciatedCardDepreciatesNothing() {
        FixedAsset asset = card("600000000", 1);

        assertThat(asset.depreciationFor(YearMonth.of(2026, 1))).isEqualByComparingTo("0");
        assertThat(asset.getNetBookValue()).isEqualByComparingTo("0");
    }

    @Test
    void reversingDepreciationNeverGoesBelowTheOpeningAccumulated() {
        FixedAsset asset = card("150000000", 45);
        asset.addDepreciation(new BigDecimal("10000000"));
        asset.removeDepreciation(new BigDecimal("10000000"));

        assertThat(asset.getAccumulatedDepreciation()).isEqualByComparingTo("150000000");
        assertThatThrownBy(() -> asset.removeDepreciation(BigDecimal.ONE)).isInstanceOf(IllegalStateException.class);
    }
}
