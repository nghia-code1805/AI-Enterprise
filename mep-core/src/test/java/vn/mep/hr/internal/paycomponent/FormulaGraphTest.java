package vn.mep.hr.internal.paycomponent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class FormulaGraphTest {

    private static final LocalDate JANUARY = LocalDate.of(2027, 1, 1);
    private static final LocalDate MARCH = LocalDate.of(2027, 3, 1);

    private static FormulaGraph.Version version(String code, LocalDate from, String formula) {
        return new FormulaGraph.Version(code, from, Formula.parse(formula));
    }

    private static PayRule rule(String code, String formula) {
        return new PayRule(
                code,
                code,
                PayComponentKind.EARNING,
                PayAppliesTo.ALL,
                Formula.parse(formula),
                TaxTreatment.TAXABLE,
                null,
                null,
                false,
                false,
                null);
    }

    @Test
    void variablesAndSystemEarningsAreKnown() {
        assertThat(FormulaGraph.problem(List.of(version("A", JANUARY, "CONTRACT_WAGE + OVERTIME + PIECEWORK"))))
                .isEmpty();
    }

    @Test
    void insuranceTaxAndUnknownNamesAreNot() {
        for (String name : List.of("INCOME_TAX", "SI_EMPLOYEE", "ADVANCE", "GROSS", "NOPE")) {
            assertThat(FormulaGraph.problem(List.of(version("A", JANUARY, name))))
                    .hasValueSatisfying(problem -> assertThat(problem).contains(name));
        }
    }

    @Test
    void refusesCycles() {
        assertThat(FormulaGraph.problem(List.of(version("A", JANUARY, "B"), version("B", JANUARY, "A"))))
                .hasValueSatisfying(problem -> assertThat(problem).contains("A, B"));
        assertThat(FormulaGraph.problem(List.of(version("A", JANUARY, "A + 1"))))
                .isPresent();
    }

    @Test
    void looksAtEveryDateOnWhichTheVersionsChange() {
        assertThat(FormulaGraph.problem(List.of(version("A", JANUARY, "B"), version("B", MARCH, "1"))))
                .as("tháng 1 chưa có B")
                .isPresent();
        assertThat(FormulaGraph.problem(
                        List.of(version("A", JANUARY, "B"), version("B", JANUARY, "1"), version("B", MARCH, "A"))))
                .as("vòng chỉ có từ tháng 3")
                .isPresent();
        assertThat(FormulaGraph.problem(List.of(
                        version("A", JANUARY, "B"),
                        version("B", JANUARY, "1"),
                        version("A", MARCH, "1"),
                        version("B", MARCH, "A"))))
                .isEmpty();
    }

    @Test
    void putsCalledComponentsFirst() {
        assertThat(FormulaGraph.ordered(List.of(rule("A", "B + C"), rule("B", "C"), rule("C", "1"))))
                .extracting(PayRule::code)
                .containsExactly("C", "B", "A");
        assertThatThrownBy(() -> FormulaGraph.ordered(List.of(rule("A", "B"), rule("B", "A"))))
                .isInstanceOf(FormulaException.class);
    }

    @Test
    void aLongChainDoesNotOverflowTheStack() {
        List<PayRule> chain = new ArrayList<>();
        for (int i = 0; i < 20_000; i++) {
            chain.add(rule("C" + i, i == 0 ? "1" : "C" + (i - 1)));
        }
        Collections.reverse(chain);
        assertThat(FormulaGraph.ordered(chain).getLast().code()).isEqualTo("C19999");
    }
}
