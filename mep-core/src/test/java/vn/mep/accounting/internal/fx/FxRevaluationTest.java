package vn.mep.accounting.internal.fx;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import vn.mep.masterdata.ExchangeRateInfo;

/**
 * Cách tính dòng đánh giá lại ngoại tệ (ADR 0041, bước 4c). Số liệu tháng 1/2027 của bộ tính tay: USD mua 25.300, bán 25.450; EUR
 * mua 26.800,5, bán 27.200.
 */
class FxRevaluationTest {

    private static final LocalDate JAN_31 = LocalDate.of(2027, 1, 31);

    private static final Map<String, ExchangeRateInfo> RATES = Map.of(
            "USD", new ExchangeRateInfo("USD", JAN_31, 11, new BigDecimal("25300.0000"), new BigDecimal("25450.0000")),
            "EUR", new ExchangeRateInfo("EUR", JAN_31, 12, new BigDecimal("26800.5000"), new BigDecimal("27200.0000")));

    @Test
    void debitBalancesUseTheBuyRateAndCreditBalancesTheSellRateRoundedOnce() {
        List<FxRevaluationRunLine.Content> lines = FxRevaluation.lines(
                List.of(
                        balance("3411", "USD", "-4000.000", "-100400000"),
                        balance("112", "USD", "10000.000", "250000000"),
                        balance("112", "EUR", "2000.500", "54013747")),
                RATES::get);

        assertThat(lines)
                .extracting(FxRevaluationRunLine.Content::accountCode, FxRevaluationRunLine.Content::currency)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("112", "EUR"),
                        org.assertj.core.groups.Tuple.tuple("112", "USD"),
                        org.assertj.core.groups.Tuple.tuple("3411", "USD"));
        // 2.000,5 × 26.800,5 = 53.614.400,25 → 53.614.400; chênh lệch −399.347.
        assertThat(lines.get(0).appliedRate()).isEqualByComparingTo("26800.5");
        assertThat(lines.get(0).revaluedAmount()).isEqualByComparingTo("53614400");
        assertThat(lines.get(0).difference()).isEqualByComparingTo("-399347");
        assertThat(lines.get(0).rateSeq()).isEqualTo(12);
        assertThat(lines.get(1).appliedRate()).isEqualByComparingTo("25300");
        assertThat(lines.get(1).difference()).isEqualByComparingTo("3000000");
        // Khoản vay dư Có dùng giá bán: −4.000 × 25.450 = −101.800.000, nợ tăng 1.400.000 (lỗ).
        assertThat(lines.get(2).appliedRate()).isEqualByComparingTo("25450");
        assertThat(lines.get(2).revaluedAmount()).isEqualByComparingTo("-101800000");
        assertThat(lines.get(2).difference()).isEqualByComparingTo("-1400000");
        assertThat(FxRevaluation.hasDifference(lines)).isTrue();
    }

    @Test
    void onlyMonetaryAccountsAreRevalued() {
        List<FxRevaluationRunLine.Content> lines = FxRevaluation.lines(
                List.of(
                        balance("242", "USD", "1000.000", "25000000"),
                        balance("1521", "USD", "1000.000", "25000000"),
                        balance("41111", "USD", "-1000.000", "-25000000"),
                        balance("1121A", "USD", "1000.000", "25000000")),
                RATES::get);

        assertThat(lines).extracting(FxRevaluationRunLine.Content::accountCode).containsExactly("1121A");
        assertThat(FxRevaluation.revalued("3411")).isTrue();
        assertThat(FxRevaluation.revalued("131")).isFalse();
        assertThat(FxRevaluation.revalued("141")).isFalse();
        assertThat(FxRevaluation.revalued("413")).isFalse();
    }

    @Test
    void aPairWithNoForeignLeftIsBroughtToZeroAndAnUnchangedPairIsKeptWithoutDifference() {
        List<FxRevaluationRunLine.Content> lines = FxRevaluation.lines(
                List.of(
                        balance("112", "USD", "0.000", "-200000"),
                        balance("112", "EUR", "2000.500", "53614400"),
                        balance("1388", "USD", "0.000", "0")),
                RATES::get);

        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).currency()).isEqualTo("EUR");
        assertThat(lines.get(0).difference()).isEqualByComparingTo("0");
        // Ngoại tệ đã về 0 mà VND còn dư Có 200.000: đưa VND về 0, theo dấu VND nên dùng giá bán.
        assertThat(lines.get(1).appliedRate()).isEqualByComparingTo("25450");
        assertThat(lines.get(1).revaluedAmount()).isEqualByComparingTo("0");
        assertThat(lines.get(1).difference()).isEqualByComparingTo("200000");
        assertThat(FxRevaluation.hasDifference(lines.subList(0, 1))).isFalse();
    }

    private static FxRevaluation.Balance balance(String account, String currency, String fx, String vnd) {
        return new FxRevaluation.Balance(account, currency, new BigDecimal(fx), new BigDecimal(vnd));
    }
}
