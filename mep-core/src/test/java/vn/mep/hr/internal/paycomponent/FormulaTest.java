package vn.mep.hr.internal.paycomponent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FormulaTest {

    private static final Map<String, BigDecimal> VALUES = Map.of(
            "AMOUNT", new BigDecimal("1040000"),
            "PAID_DAYS", new BigDecimal("25"),
            "STANDARD_DAYS", new BigDecimal("26"),
            "UNPAID_DAYS", BigDecimal.ONE);

    private static BigDecimal value(String text) {
        return Formula.parse(text).evaluate(name -> VALUES.getOrDefault(name, BigDecimal.ZERO));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            1 + 2 * 3                                | 7
            (1 + 2) * 3                              | 9
            10 - 4 - 3                               | 3
            12 / 4 / 3                               | 1
            -2 * -3                                  | 6
            0.1 + 0.2                                | 0.3
            AMOUNT * PAID_DAYS / STANDARD_DAYS       | 1000000
            IF(UNPAID_DAYS = 0, AMOUNT, 0)           | 0
            IF(UNPAID_DAYS <> 0, 1, 2)               | 1
            IF(PAID_DAYS >= 25, 1, 2)                | 1
            IF(PAID_DAYS > 25, 1, 2)                 | 2
            IF(PAID_DAYS <= 25, 1, 2)                | 1
            IF(PAID_DAYS < 25, 1, 2)                 | 2
            MIN(3, 1, 2)                             | 1
            MAX(3, 1 + 9, 2)                         | 10
            IF(UNPAID_DAYS = 0, 1 / 0, 5)            | 5
            """)
    void followsUsualArithmetic(String text, BigDecimal expected) {
        assertThat(value(text)).isEqualByComparingTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                " ",
                "1 +",
                "(1",
                "1)",
                "1 2",
                "amount",
                "1.",
                ".5",
                "1,5",
                "IF(1, 2, 3)",
                "IF(1 = 1, 2)",
                "MIN(1)",
                "MIN",
                "1 = 1",
                "AMOUNT(1)",
                "#x",
                "'a'",
                "T(java.lang.Runtime)",
                "AMOUNT.CLASS",
                "1234567890123456789",
                "0.12345678901"
            })
    void refusesAnythingOutsideTheLanguage(String text) {
        assertThatThrownBy(() -> Formula.parse(text)).isInstanceOf(FormulaException.class);
    }

    @Test
    void limitsLengthAndDepth() {
        assertThat(Formula.parse("1" + "+1".repeat(249)).evaluate(name -> BigDecimal.ZERO))
                .isEqualByComparingTo("250");
        assertThatThrownBy(() -> Formula.parse("1" + " ".repeat(500))).hasMessageContaining("500 ký tự");
        assertThat(value("(".repeat(30) + "1" + ")".repeat(30))).isEqualByComparingTo("1");
        assertThatThrownBy(() -> Formula.parse("(".repeat(31) + "1" + ")".repeat(31)))
                .hasMessageContaining("lồng quá");
        assertThatThrownBy(() -> Formula.parse("-".repeat(400) + "1")).hasMessageContaining("lồng quá");
    }

    @Test
    void divisionByZeroAndHugeNumbersFailWhenEvaluated() {
        assertThatThrownBy(() -> value("AMOUNT / 0")).hasMessage("Chia cho 0.");
        assertThatThrownBy(() -> value("AMOUNT" + "*AMOUNT".repeat(60))).hasMessage("Kết quả quá lớn.");
        assertThat(value("1" + "/AMOUNT".repeat(60))).isZero();
    }

    @Test
    void collectsNamesButNotFunctions() {
        assertThat(Formula.parse("MAX(A_1, IF(B = 0, C, A_1))").names()).containsExactly("A_1", "B", "C");
    }
}
