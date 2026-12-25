package vn.mep.hr.internal.payroll;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Tổng hợp thuế năm theo số tính tay ở mục 5 của {@code docs/phases/gd4/data/README.md}. */
class AnnualIncomeTaxTest {

    private static final PayrollParams.Tax TAX = new PayrollParams.Tax(
            vnd(15_500_000),
            vnd(6_200_000),
            List.of(
                    new IncomeTax.Bracket(vnd(0), vnd(5)),
                    new IncomeTax.Bracket(vnd(10_000_000), vnd(10)),
                    new IncomeTax.Bracket(vnd(30_000_000), vnd(20)),
                    new IncomeTax.Bracket(vnd(60_000_000), vnd(30)),
                    new IncomeTax.Bracket(vnd(100_000_000), vnd(35))),
            vnd(10),
            vnd(5_000_000),
            vnd(20),
            Map.of());

    @Test
    void aBonusInOneMonthIsSpreadOverTheYear() {
        // 11 tháng lương 20 triệu, tháng cuối thêm thưởng 50 triệu; bảo hiểm 2,1 triệu mỗi tháng.
        AnnualIncomeTax.Result year = AnnualIncomeTax.of(vnd(290_000_000), vnd(25_200_000), 0, vnd(8_300_000), TAX);
        assertThat(year.selfDeduction()).isEqualByComparingTo("186000000");
        assertThat(year.taxable()).isEqualByComparingTo("78800000");
        assertThat(year.tax()).isEqualByComparingTo("3940000");
        assertThat(year.difference()).as("nộp thừa").isEqualByComparingTo("-4360000");
    }

    @Test
    void dependentsCountByMonthAndTheIncomeBelowTheDeductionsIsNotTaxed() {
        AnnualIncomeTax.Result taxed = AnnualIncomeTax.of(vnd(400_000_000), vnd(40_000_000), 5, BigDecimal.ZERO, TAX);
        assertThat(taxed.dependentDeduction()).isEqualByComparingTo("31000000");
        assertThat(taxed.taxable()).isEqualByComparingTo("143000000");
        // 120 triệu × 5% + 23 triệu × 10%.
        assertThat(taxed.tax()).isEqualByComparingTo("8300000");
        assertThat(taxed.difference()).as("còn phải nộp").isEqualByComparingTo("8300000");

        AnnualIncomeTax.Result untaxed = AnnualIncomeTax.of(vnd(100_000_000), vnd(10_000_000), 0, vnd(500_000), TAX);
        assertThat(untaxed.taxable()).isZero();
        assertThat(untaxed.difference()).isEqualByComparingTo("-500000");
    }

    private static BigDecimal vnd(long value) {
        return BigDecimal.valueOf(value);
    }
}
