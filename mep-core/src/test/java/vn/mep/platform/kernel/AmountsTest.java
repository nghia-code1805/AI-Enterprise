package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.junit.jupiter.api.Test;

/**
 * Làm tròn tiền và số lượng ở một chỗ duy nhất (ADR 0015): {@code HALF_UP}, VND scale 0, đơn giá và số lượng scale 4,
 * làm tròn một lần ở cuối phép tính dẫn xuất. So bằng {@code isEqualByComparingTo} và kiểm riêng {@code scale()}:
 * {@code compareTo} bỏ qua scale nên một kết quả scale sai vẫn xanh nếu chỉ so giá trị.
 */
class AmountsTest {

    @Test
    void constantsFollowAdr0015() {
        assertThat(Amounts.ROUNDING).isEqualTo(RoundingMode.HALF_UP);
        assertThat(Amounts.VND_SCALE).isZero();
        assertThat(Amounts.QUANTITY_SCALE).isEqualTo(4);
        assertThat(Amounts.UNIT_PRICE_SCALE).isEqualTo(4);
    }

    @Test
    void vndRoundsHalfUpToWholeDong() {
        BigDecimal rounded = Amounts.vnd(new BigDecimal("1234.5"));

        assertThat(rounded).isEqualByComparingTo("1235");
        assertThat(rounded.scale()).isZero();
    }

    @Test
    void vndRoundsDownBelowHalf() {
        BigDecimal rounded = Amounts.vnd(new BigDecimal("1234.4999"));

        assertThat(rounded).isEqualByComparingTo("1234");
        assertThat(rounded.scale()).isZero();
    }

    @Test
    void vndRoundsNegativeHalfAwayFromZero() {
        BigDecimal rounded = Amounts.vnd(new BigDecimal("-1234.5"));

        assertThat(rounded).isEqualByComparingTo("-1235");
        assertThat(rounded.scale()).isZero();
    }

    @Test
    void vndRaisesScaleOfAWholeNumberToZero() {
        // 1E+3 có scale -3: kết quả phải về scale 0 chứ không giữ ký pháp khoa học.
        BigDecimal rounded = Amounts.vnd(new BigDecimal("1E+3"));

        assertThat(rounded).isEqualByComparingTo("1000");
        assertThat(rounded.scale()).isZero();
        assertThat(rounded.toPlainString()).isEqualTo("1000");
    }

    @Test
    void quantityRoundsHalfUpToFourDecimals() {
        BigDecimal rounded = Amounts.quantity(new BigDecimal("1.23455"));

        assertThat(rounded).isEqualByComparingTo("1.2346");
        assertThat(rounded.scale()).isEqualTo(4);
    }

    @Test
    void quantityPadsToFourDecimals() {
        BigDecimal rounded = Amounts.quantity(new BigDecimal("2"));

        assertThat(rounded).isEqualByComparingTo("2");
        assertThat(rounded.scale()).isEqualTo(4);
    }

    @Test
    void unitPriceRoundsHalfUpToFourDecimals() {
        BigDecimal rounded = Amounts.unitPrice(new BigDecimal("10000.12345"));

        assertThat(rounded).isEqualByComparingTo("10000.1235");
        assertThat(rounded.scale()).isEqualTo(4);
    }

    @Test
    void lineAmountMultipliesThenRoundsOnceToVnd() {
        // 2.5000 × 10000.5000 = 25001.25000000 → làm tròn VND một lần ở cuối = 25001.
        BigDecimal amount = Amounts.lineAmount(new BigDecimal("2.5000"), new BigDecimal("10000.5000"));

        assertThat(amount).isEqualByComparingTo("25001");
        assertThat(amount.scale()).isZero();
    }

    @Test
    void lineAmountDoesNotRoundTheFactorsBeforeMultiplying() {
        // 0.00005 × 30000 = 1.5 → 2. Nếu làm tròn số lượng về 4 chữ số trước (0.0001) thì ra 3: sai.
        BigDecimal amount = Amounts.lineAmount(new BigDecimal("0.00005"), new BigDecimal("30000"));

        assertThat(amount).isEqualByComparingTo("2");
        assertThat(amount.scale()).isZero();
    }

    @Test
    void vndPercentOfRoundsOnceAtTheEnd() {
        // 1000001 × 10 / 100 = 100000.1 → 100000.
        BigDecimal tax = Amounts.vndPercentOf(new BigDecimal("1000001"), new BigDecimal("10"));

        assertThat(tax).isEqualByComparingTo("100000");
        assertThat(tax.scale()).isZero();
    }

    @Test
    void vndPercentOfRoundsHalfUp() {
        // 15 × 10 / 100 = 1.5 → 2.
        BigDecimal tax = Amounts.vndPercentOf(new BigDecimal("15"), new BigDecimal("10"));

        assertThat(tax).isEqualByComparingTo("2");
        assertThat(tax.scale()).isZero();
    }

    @Test
    void vndPercentOfDoesNotRoundTheRateBeforeApplyingIt() {
        // 5.5% của 1000 = 55; nếu tỷ lệ bị làm tròn về số nguyên (6) thì ra 60.
        BigDecimal tax = Amounts.vndPercentOf(new BigDecimal("1000"), new BigDecimal("5.5"));

        assertThat(tax).isEqualByComparingTo("55");
        assertThat(tax.scale()).isZero();
    }

    @Test
    void divideRoundsToTheRequestedScale() {
        BigDecimal quotient = Amounts.divide(new BigDecimal("10"), new BigDecimal("3"), 4);

        assertThat(quotient).isEqualByComparingTo("3.3333");
        assertThat(quotient.scale()).isEqualTo(4);
    }

    @Test
    void divideRoundsHalfUp() {
        BigDecimal quotient = Amounts.divide(new BigDecimal("2"), new BigDecimal("3"), 2);

        assertThat(quotient).isEqualByComparingTo("0.67");
        assertThat(quotient.scale()).isEqualTo(2);
    }

    @Test
    void divideByZeroThrowsArithmeticException() {
        assertThatThrownBy(() -> Amounts.divide(new BigDecimal("1"), BigDecimal.ZERO, 2))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void zeroDividedByZeroThrowsArithmeticException() {
        assertThatThrownBy(() -> Amounts.divide(BigDecimal.ZERO, BigDecimal.ZERO, 2))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void nullArgumentsAreRejectedWithTheParameterName() {
        BigDecimal one = BigDecimal.ONE;

        assertThatNullPointerException().isThrownBy(() -> Amounts.vnd(null)).withMessageContaining("value");
        assertThatNullPointerException()
                .isThrownBy(() -> Amounts.quantity(null))
                .withMessageContaining("value");
        assertThatNullPointerException()
                .isThrownBy(() -> Amounts.unitPrice(null))
                .withMessageContaining("value");
        assertThatNullPointerException()
                .isThrownBy(() -> Amounts.lineAmount(null, one))
                .withMessageContaining("quantity");
        assertThatNullPointerException()
                .isThrownBy(() -> Amounts.lineAmount(one, null))
                .withMessageContaining("unitPrice");
        assertThatNullPointerException()
                .isThrownBy(() -> Amounts.vndPercentOf(null, one))
                .withMessageContaining("base");
        assertThatNullPointerException()
                .isThrownBy(() -> Amounts.vndPercentOf(one, null))
                .withMessageContaining("ratePercent");
        assertThatNullPointerException()
                .isThrownBy(() -> Amounts.divide(null, one, 2))
                .withMessageContaining("dividend");
        assertThatNullPointerException()
                .isThrownBy(() -> Amounts.divide(one, null, 2))
                .withMessageContaining("divisor");
    }

    @Test
    void exchangeRateKeepsFourDecimalsHalfUp() {
        BigDecimal rate = Amounts.exchangeRate(new BigDecimal("25431.23455"));

        assertThat(Amounts.EXCHANGE_RATE_SCALE).isEqualTo(4);
        assertThat(rate).isEqualByComparingTo("25431.2346");
        assertThat(rate.scale()).isEqualTo(4);
    }

    @Test
    void foreignRoundsToMinorUnitsOfTheCurrency() {
        assertThat(Amounts.foreign(new BigDecimal("12.345"), 2)).isEqualByComparingTo("12.35");
        assertThat(Amounts.foreign(new BigDecimal("12.345"), 2).scale()).isEqualTo(2);
        assertThat(Amounts.foreign(new BigDecimal("1000.5"), 0)).isEqualByComparingTo("1001");
        assertThat(Amounts.foreign(new BigDecimal("1000.5"), 0).scale()).isZero();
        assertThatThrownBy(() -> Amounts.foreign(BigDecimal.ONE, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Amounts.foreign(BigDecimal.ONE, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void vndOfForeignRoundsOnceAtTheEnd() {
        // 100,00 USD × 25.431,2346 = 2.543.123,46 → 2.543.123 VND; nhân đúng như nhận vào rồi làm tròn một lần
        assertThat(Amounts.vndOfForeign(new BigDecimal("100.00"), new BigDecimal("25431.2346")))
                .isEqualByComparingTo("2543123");
        // 0,4 × 6,25 = 2,5 đúng: nhân nguyên rồi mới làm tròn HALF_UP ra 3 (làm tròn 0,4 về 0 trước thì ra 0)
        assertThat(Amounts.vndOfForeign(new BigDecimal("0.4"), new BigDecimal("6.25")))
                .isEqualByComparingTo("3");
        assertThat(Amounts.vndOfForeign(new BigDecimal("0.4"), new BigDecimal("6.25"))
                        .scale())
                .isZero();
        assertThatNullPointerException().isThrownBy(() -> Amounts.vndOfForeign(BigDecimal.ONE, null));
    }
}
