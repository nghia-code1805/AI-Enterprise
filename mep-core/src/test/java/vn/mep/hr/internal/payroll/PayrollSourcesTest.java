package vn.mep.hr.internal.payroll;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.calendar.WorkCalendar;
import vn.mep.hr.internal.payroll.PayslipResult.Issue;
import vn.mep.hr.internal.personnel.CostGroup;

/** Vấn đề thấy ngay khi đọc nguồn của một người. */
class PayrollSourcesTest {

    private static final WorkCalendar CALENDAR =
            new WorkCalendar(Set.of(DayOfWeek.SUNDAY), Set.of(), BigDecimal.valueOf(8));

    @Test
    void hoursReportedInTheWorkshopAreComparedWithTheTimesheet() {
        assertThat(issues("10")).as("8 giờ thường và 2 giờ làm thêm").isEmpty();
        assertThat(issues("10.5")).singleElement().satisfies(issue -> {
            assertThat(issue.severity()).isEqualTo(PayslipResult.Severity.WARNING);
            assertThat(issue.message()).contains("(10.5)", "(10)");
        });
    }

    private static List<Issue> issues(String reported) {
        BigDecimal zero = BigDecimal.ZERO;
        PayrollInputs.Day day = new PayrollInputs.Day(
                LocalDate.of(2027, 1, 4),
                DayType.NORMAL,
                BigDecimal.valueOf(8),
                zero,
                BigDecimal.valueOf(2),
                zero,
                null,
                zero);
        PayrollInputs.Person person =
                new PayrollInputs.Person(null, null, List.of(), List.of(day), List.of(), Map.of(), 0, zero, null, zero);
        return PayrollSources.issues(CostGroup.DIRECT_LABOR, person, new BigDecimal(reported), CALENDAR);
    }
}
