package vn.mep.hr.internal.leave;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import vn.mep.hr.internal.calendar.WorkCalendar;
import vn.mep.platform.kernel.FieldViolation;

/** Luật của đơn nghỉ trên lịch nghỉ Chủ nhật, lễ 01/01/2027 (thứ Sáu). */
class LeaveRulesTest {

    private static final WorkCalendar CALENDAR =
            new WorkCalendar(Set.of(DayOfWeek.SUNDAY), Set.of(LocalDate.of(2027, 1, 1)), BigDecimal.valueOf(8));

    @ParameterizedTest(name = "{0} {1} tới {2}, {3} ngày → {4}")
    @CsvSource({
        "ANNUAL,2027-01-05,2027-01-06,2,",
        "ANNUAL,2027-01-05,2027-01-06,1.5,",
        "ANNUAL,2027-01-05,2027-01-06,1,days",
        "ANNUAL,2027-01-05,2027-01-06,2.5,days",
        "ANNUAL,2027-01-05,2027-01-05,0,days",
        "ANNUAL,2027-01-05,2027-01-05,0.00001,days",
        // Thứ Bảy 02 tới thứ Hai 04, giữa có Chủ nhật.
        "UNPAID,2027-01-02,2027-01-04,2,",
        "UNPAID,2027-01-02,2027-01-04,3,days",
        "UNPAID,2027-01-01,2027-01-01,1,fromDate",
        "UNPAID,2027-01-06,2027-01-05,1,toDate",
        "HOLIDAY,2027-01-05,2027-01-05,1,leaveType",
        "ANNUAL,2026-12-31,2027-01-02,2,toDate",
        "SOCIAL_INSURANCE,2026-12-31,2027-01-02,2,",
        "SOCIAL_INSURANCE,2027-01-01,2028-01-02,300,toDate"
    })
    void datesAndDays(LeaveType type, LocalDate from, LocalDate to, BigDecimal days, @Nullable String field) {
        LeaveRequest.Content content = content(type, from, to, days);
        List<FieldViolation> violations = new ArrayList<>(LeaveRules.ofDates(content));
        if (violations.isEmpty()) {
            violations.addAll(LeaveRules.ofDays(content, CALENDAR));
        }

        assertThat(violations)
                .extracting(FieldViolation::field)
                .containsExactlyElementsOf(field == null ? List.of() : List.of(field));
    }

    @Test
    void theLastDayTakesThePartialDay() {
        Map<LocalDate, BigDecimal> days = LeaveRules.byDate(
                content(LeaveType.UNPAID, LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 5), new BigDecimal("2.5")),
                CALENDAR);

        assertThat(days)
                .containsExactly(
                        Map.entry(LocalDate.of(2027, 1, 2), BigDecimal.ONE),
                        Map.entry(LocalDate.of(2027, 1, 4), BigDecimal.ONE),
                        Map.entry(LocalDate.of(2027, 1, 5), new BigDecimal("0.5")));
    }

    private static LeaveRequest.Content content(LeaveType type, LocalDate from, LocalDate to, BigDecimal days) {
        return new LeaveRequest.Content(UUID.randomUUID(), type, from, to, days, null);
    }
}
