package vn.mep.finance.internal.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Kỳ thuế và nhóm tài khoản của từng loại thuế (ADR 0071). */
class TaxPeriodTest {

    @Test
    void aMonthAQuarterOrAYearEndsOnItsLastDay() {
        assertThat(TaxPeriod.of("2028-02").end()).isEqualTo(LocalDate.of(2028, 2, 29));
        assertThat(TaxPeriod.of("2026-Q1").end()).isEqualTo(LocalDate.of(2026, 3, 31));
        assertThat(TaxPeriod.of("2026-Q4").end()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(TaxPeriod.of("2026").end()).isEqualTo(LocalDate.of(2026, 12, 31));
    }

    @Test
    void anythingElseIsNotAPeriod() {
        for (String broken : List.of(
                "", "26", "2026-6", "2026-00", "2026-13", "2026-Q5", "2026-q1", "2026-06-01", " 2026", "1999")) {
            assertThat(TaxPeriod.parse(broken)).as(broken).isEmpty();
        }
    }

    @Test
    void personalIncomeTaxHasNoTypeBecausePayrollKeepsIt() {
        assertThat(TaxType.ofAccount("333111")).contains(TaxType.VAT);
        assertThat(TaxType.ofAccount("33382")).contains(TaxType.OTHER);
        assertThat(TaxType.ofAccount("3335")).isEmpty();
        assertThat(TaxType.ofAccount("3331")).isEmpty();
    }
}
