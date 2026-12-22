package vn.mep.accounting.internal.closing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Phép tính dòng của chứng từ kết chuyển (ADR 0042), không Spring, không database. */
class ClosingTest {

    private static final Closing.Accounts DEFAULT = new Closing.Accounts("511", "911", "4212");

    @Test
    void deductionsFlowIntoRevenueThenEverythingIntoTheResultAndTheResultIntoRetainedEarnings() {
        Map<String, BigDecimal> balances = new LinkedHashMap<>();
        balances.put("511", new BigDecimal("-800000000"));
        balances.put("521", new BigDecimal("20000000"));
        balances.put("632", new BigDecimal("450000000"));
        balances.put("8212", new BigDecimal("-4000000"));
        balances.put("911", new BigDecimal("1000"));
        balances.put("112", new BigDecimal("999"));
        balances.put("627", new BigDecimal("5"));

        List<ClosingRunLine.Content> lines = Closing.lines(balances, DEFAULT);

        assertThat(lines)
                .extracting(ClosingRunLine.Content::step, ClosingRunLine.Content::accountCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(Closing.Step.DEDUCTION, "521"),
                        org.assertj.core.groups.Tuple.tuple(Closing.Step.RESULT, "511"),
                        org.assertj.core.groups.Tuple.tuple(Closing.Step.RESULT, "632"),
                        org.assertj.core.groups.Tuple.tuple(Closing.Step.RESULT, "8212"),
                        org.assertj.core.groups.Tuple.tuple(Closing.Step.SUMMARY, "911"));
        assertThat(lines.get(1).amount()).isEqualByComparingTo("-780000000");
        // 911: số dư 1.000 cộng −780.000.000 + 450.000.000 − 4.000.000.
        assertThat(lines.get(4).balance()).isEqualByComparingTo("1000");
        assertThat(lines.get(4).amount()).isEqualByComparingTo("-333999000");
        assertThat(lines.get(4).targetAccount()).isEqualTo("4212");
        assertThat(Closing.netResult(lines)).isEqualByComparingTo("333999000");
        assertThat(Closing.hasTransfer(lines)).isTrue();
    }

    @Test
    void aTargetWithNoBalanceGetsALineAndZeroLinesDoNotCountAsWork() {
        Map<String, BigDecimal> balances = Map.of("521", new BigDecimal("10000000"));
        List<ClosingRunLine.Content> lines = Closing.lines(balances, DEFAULT);
        assertThat(lines).hasSize(3);
        assertThat(lines.get(1).accountCode()).isEqualTo("511");
        assertThat(lines.get(1).balance()).isEqualByComparingTo("0");
        assertThat(lines.get(1).amount()).isEqualByComparingTo("10000000");
        assertThat(Closing.netResult(lines)).isEqualByComparingTo("-10000000");

        // 511 vừa đủ bù 521: dòng 511 có số chuyển 0, vẫn còn dòng giảm trừ nên vẫn là việc.
        Map<String, BigDecimal> even = Map.of("521", new BigDecimal("5"), "511", new BigDecimal("-5"));
        List<ClosingRunLine.Content> evenLines = Closing.lines(even, DEFAULT);
        assertThat(evenLines).hasSize(2);
        assertThat(evenLines.get(1).amount()).isEqualByComparingTo("0");
        assertThat(Closing.hasTransfer(evenLines)).isTrue();
        assertThat(Closing.hasTransfer(Closing.lines(Map.of("112", BigDecimal.ONE), DEFAULT)))
                .isFalse();
    }

    @Test
    void chosenDetailAccountsReceiveTheTransfers() {
        Map<String, BigDecimal> balances =
                Map.of("521", new BigDecimal("3"), "5111", new BigDecimal("-10"), "9112", new BigDecimal("2"));
        List<ClosingRunLine.Content> lines = Closing.lines(balances, new Closing.Accounts("5111", "9111", "42121"));
        assertThat(lines)
                .extracting(ClosingRunLine.Content::accountCode, ClosingRunLine.Content::targetAccount)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("521", "5111"),
                        org.assertj.core.groups.Tuple.tuple("5111", "9111"),
                        org.assertj.core.groups.Tuple.tuple("9111", "42121"),
                        org.assertj.core.groups.Tuple.tuple("9112", "42121"));
        assertThat(lines.get(1).amount()).isEqualByComparingTo("-7");
        assertThat(lines.get(2).amount()).isEqualByComparingTo("-7");
        assertThat(Closing.netResult(lines)).isEqualByComparingTo("5");
    }

    @Test
    void revenueAndIncomeComeBeforeCostsWithinTheResultStep() {
        Map<String, BigDecimal> balances = new LinkedHashMap<>();
        balances.put("8212", new BigDecimal("-4"));
        balances.put("632", new BigDecimal("50"));
        balances.put("711", new BigDecimal("-8"));
        balances.put("6428", new BigDecimal("12"));
        balances.put("515", new BigDecimal("-5"));
        balances.put("82111", new BigDecimal("6"));
        balances.put("511", new BigDecimal("-100"));
        balances.put("6411", new BigDecimal("20"));

        assertThat(Closing.lines(balances, DEFAULT))
                .extracting(ClosingRunLine.Content::accountCode)
                .containsExactly("511", "515", "711", "632", "6411", "6428", "82111", "8212", "911");
    }
}
