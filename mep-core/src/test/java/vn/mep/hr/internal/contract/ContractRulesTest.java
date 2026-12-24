package vn.mep.hr.internal.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import vn.mep.platform.kernel.FieldViolation;

/** Luật của điều khoản hợp đồng (thiết kế GĐ 4 mục 3); dãy hợp đồng của một nhân viên kiểm ở {@code ContractIT}. */
class ContractRulesTest {

    private static final LocalDate START = LocalDate.of(2027, 1, 1);

    @ParameterizedTest(name = "{0} tới {1}, thuế {2}: {3}")
    @CsvSource({
        "INDEFINITE,,PROGRESSIVE,",
        "INDEFINITE,2027-12-31,PROGRESSIVE,endDate",
        "FIXED_TERM,2027-12-31,PROGRESSIVE,",
        "FIXED_TERM,,PROGRESSIVE,endDate",
        "PROBATION,,PROGRESSIVE,endDate",
        "SERVICE,,FLAT,",
        "SERVICE,2028-12-31,FLAT_COMMITTED,",
        "FIXED_TERM,2026-12-31,PROGRESSIVE,endDate",
        "INDEFINITE,,FLAT,taxMethod",
        "INDEFINITE,,NON_RESIDENT,",
        // Hợp đồng từ 01/01 tới 31/3 là đủ 3 tháng nên không được khấu trừ 10%; tới 30/3 là dưới 3 tháng.
        "FIXED_TERM,2027-03-31,FLAT,taxMethod",
        "FIXED_TERM,2027-03-30,FLAT,",
        "PROBATION,2027-02-28,FLAT_COMMITTED,"
    })
    void termsAreChecked(ContractType type, @Nullable LocalDate end, TaxMethod tax, @Nullable String field) {
        List<FieldViolation> violations = ContractRules.ofTerms(terms(type, START, end, tax), START);

        assertThat(violations)
                .extracting(FieldViolation::field)
                .containsExactlyElementsOf(field == null ? List.of() : List.of(field));
    }

    @Test
    void anAmendmentCountsTheTermFromTheBaseContract() {
        LocalDate february = START.plusMonths(1);
        Contract.Terms extended = terms(ContractType.FIXED_TERM, february, LocalDate.of(2027, 4, 15), TaxMethod.FLAT);

        assertThat(ContractRules.ofTerms(extended, february)).isEmpty();
        assertThat(ContractRules.ofTerms(extended, START))
                .as("tính từ hợp đồng gốc đã quá 3 tháng")
                .extracting(FieldViolation::field)
                .containsExactly("taxMethod");
    }

    private static Contract.Terms terms(ContractType type, LocalDate from, @Nullable LocalDate end, TaxMethod tax) {
        return new Contract.Terms(type, from, end, WageType.TIME, new BigDecimal("10000000"), tax, true, true, true);
    }
}
