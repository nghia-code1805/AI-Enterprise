package vn.mep.accounting.internal.tax;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Phép tính thuế thu nhập doanh nghiệp so với số tính tay ở {@code docs/phases/bo-sung/data/README.md}, tình huống 34–37. */
class IncomeTaxTest {

    private static final IncomeTax.Rates RATES = new IncomeTax.Rates(
            new BigDecimal("15"),
            new BigDecimal("3000000000"),
            new BigDecimal("17"),
            new BigDecimal("50000000000"),
            new BigDecimal("20"));

    @Test
    void fourQuartersAndTheYearBookOnlyTheDifference() {
        IncomeTax.Item twenty = item(IncomeTaxItemKind.INCREASE, null, "20000000");
        assertThat(run("300000000", "0", "20", "0", twenty)).isEqualTo("320000000|64000000|64000000");
        assertThat(run("-200000000", "64000000", "20", "0", twenty)).isEqualTo("0|0|-64000000");
        assertThat(run("200000000", "0", "20", "0", twenty)).isEqualTo("220000000|44000000|44000000");
        assertThat(run("800000000", "44000000", "20", "0", twenty)).isEqualTo("820000000|164000000|120000000");
        assertThat(run(
                        "800000000",
                        "164000000",
                        "20",
                        "0",
                        item(IncomeTaxItemKind.INCREASE, null, "50000000"),
                        item(IncomeTaxItemKind.LOSS, 2024, "150000000")))
                .isEqualTo("700000000|140000000|-24000000");
    }

    @Test
    void theTaxIsRoundedOnceAtTheEnd() {
        assertThat(run("123456789", "0", "17", "0")).isEqualTo("123456789|20987654|20987654");
        assertThat(run("123456789", "0", "17", "30")).isEqualTo("123456789|14691358|14691358");
        assertThat(run("123456789", "0", "17", "100")).isEqualTo("123456789|0|0");
    }

    @Test
    void decreasesAndExemptIncomeLowerTheIncome() {
        assertThat(run(
                        "100000000",
                        "0",
                        "20",
                        "0",
                        item(IncomeTaxItemKind.DECREASE, null, "10000000"),
                        item(IncomeTaxItemKind.EXEMPT, null, "20000000")))
                .isEqualTo("70000000|14000000|14000000");
    }

    @Test
    void theRateFollowsTheRevenueOfThePreviousYear() {
        assertThat(suggested("3050000000")).isEqualTo("17");
        assertThat(suggested("3000000000")).isEqualTo("15");
        assertThat(suggested("50000000000")).isEqualTo("17");
        assertThat(suggested("50000000001")).isEqualTo("20");
    }

    private static String suggested(String revenue) {
        return RATES.suggest(new BigDecimal(revenue)).toPlainString();
    }

    private static IncomeTax.Item item(IncomeTaxItemKind kind, @Nullable Integer lossYear, String amount) {
        return new IncomeTax.Item(kind, lossYear, "Dòng mẫu", new BigDecimal(amount));
    }

    /** Thu nhập tính thuế | thuế lũy kế | số ghi. */
    private static String run(String profit, String booked, String rate, String reduction, IncomeTax.Item... items) {
        IncomeTax.Result result = IncomeTax.compute(
                new IncomeTax.Inputs(
                        List.of(items),
                        BigDecimal.ZERO,
                        null,
                        new BigDecimal(rate),
                        null,
                        new BigDecimal(reduction),
                        null,
                        BigDecimal.ZERO,
                        null),
                new IncomeTax.Ledger(new BigDecimal(profit), new BigDecimal(booked), BigDecimal.ZERO, null, null));
        return result.taxableIncome().toPlainString() + "|"
                + result.cumulativeTax().toPlainString() + "|" + result.amount().toPlainString();
    }
}
