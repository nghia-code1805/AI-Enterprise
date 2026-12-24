package vn.mep.hr.internal.payroll;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.hr.internal.calendar.PayrollSetting;
import vn.mep.hr.internal.calendar.StandardDaysMode;
import vn.mep.hr.internal.calendar.WageRegionCode;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;

/** Tham số nạp sẵn ở {@code plt.legal_param} ra đúng số của mục 5 bộ số liệu cổng GĐ 4 khi mức đổi giữa hai năm. */
@MepWorkerIntegrationTest
class PayrollParamsReaderIT {

    private static final PayrollSetting.Content SETTING = new PayrollSetting.Content(
            Set.of(DayOfWeek.SUNDAY), BigDecimal.valueOf(8), StandardDaysMode.CALENDAR, null, false, false);

    @Autowired
    PayrollParamsReader reader;

    @Autowired
    TransactionTemplate transactions;

    private PayrollParams read(LocalDate monthEnd, LocalDate payDate, PayrollSetting.Content setting) {
        UUID tenant = TenantFixtures.newTenant();
        return Objects.requireNonNull(TenantFixtures.asTenant(
                tenant,
                () -> transactions.execute(
                        status -> reader.read(monthEnd, payDate, setting, List.of("pit.exempt.meal")))));
    }

    @Test
    void insuranceFollowsTheWageMonthAndTaxTheDateOfPayment() {
        PayrollParams december = read(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 5), SETTING);
        PayrollParams january = read(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 5), SETTING);
        PayrollParams june = read(LocalDate.of(2026, 6, 30), LocalDate.of(2026, 7, 5), SETTING);

        assertThat(cap(december)).isEqualByComparingTo("50600000");
        assertThat(cap(june)).isEqualByComparingTo("46800000");
        assertThat(december.insurance().minimumWages().get(WageRegionCode.I)).isEqualByComparingTo("5310000");
        assertThat(january.insurance().minimumWages().get(WageRegionCode.I)).isEqualByComparingTo("5700000");
        assertThat(january.tax().exemptions().get("pit.exempt.meal")).isEqualByComparingTo("1200000");
        assertThat(IncomeTax.progressive(
                        new BigDecimal("98631000"), december.tax().brackets(), 1))
                .as("120tr trừ bảo hiểm 5.869.000 và bản thân 15,5tr")
                .isEqualByComparingTo("20089300");
    }

    @Test
    void companySettingsChooseTheAccidentRateAndTheYearlyLimit() {
        PayrollSetting.Content reduced = new PayrollSetting.Content(
                Set.of(DayOfWeek.SUNDAY), BigDecimal.valueOf(8), StandardDaysMode.CALENDAR, null, true, true);
        LocalDate monthEnd = LocalDate.of(2027, 1, 31);
        PayrollParams normal = read(monthEnd, monthEnd, SETTING);
        PayrollParams special = read(monthEnd, monthEnd, reduced);
        assertThat(normal.insurance().accidentEmployer()).isEqualByComparingTo("0.5");
        assertThat(special.insurance().accidentEmployer()).isEqualByComparingTo("0.3");
        assertThat(normal.overtime().yearLimit()).isEqualByComparingTo("200");
        assertThat(special.overtime().yearLimit()).isEqualByComparingTo("300");
    }

    private static BigDecimal cap(PayrollParams params) {
        return params.insurance().referenceLevel().multiply(params.insurance().wageCapMultiple());
    }
}
