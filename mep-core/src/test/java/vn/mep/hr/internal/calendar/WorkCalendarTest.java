package vn.mep.hr.internal.calendar;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Lịch và giờ ban đêm; tháng 01/2027 của bộ số liệu cổng GĐ 4: công chuẩn 26, gồm cả ngày lễ 01/01. */
class WorkCalendarTest {

    private static final LocalDate NEW_YEAR = LocalDate.of(2027, 1, 1);

    private final WorkCalendar calendar = new WorkCalendar(
            Set.of(DayOfWeek.SUNDAY), Set.of(NEW_YEAR, LocalDate.of(2027, 1, 31)), BigDecimal.valueOf(8));

    @Test
    void aHolidayOnAWorkingDayIsStillAStandardDay() {
        assertThat(calendar.calendarDays(YearMonth.of(2027, 1))).isEqualTo(26);
        assertThat(calendar.workdays(NEW_YEAR, LocalDate.of(2027, 1, 31))).hasSize(25);
        assertThat(calendar.typeOf(NEW_YEAR)).isEqualTo(DayType.HOLIDAY);
        assertThat(calendar.typeOf(LocalDate.of(2027, 1, 3))).isEqualTo(DayType.REST);
        assertThat(calendar.typeOf(LocalDate.of(2027, 1, 4))).isEqualTo(DayType.NORMAL);
        assertThat(calendar.typeOf(LocalDate.of(2027, 1, 31)))
                .as("lễ trùng Chủ nhật là ngày lễ, làm việc trả theo ngày lễ")
                .isEqualTo(DayType.HOLIDAY);
    }

    @ParameterizedTest(name = "{0}-{1}: {2} giờ đêm")
    @CsvSource({
        "08:00,17:00,0",
        "22:00,06:00,8",
        "14:00,22:00,0",
        "18:00,02:30,4.5",
        "00:00,08:00,6",
        "05:30,14:00,0.5",
        "20:00,20:00,8",
        "23:00,23:00,8"
    })
    void nightHoursAreThePartBetweenTenAndSix(LocalTime start, LocalTime end, BigDecimal expected) {
        assertThat(NightHours.within(start, end)).isEqualByComparingTo(expected);
    }
}
