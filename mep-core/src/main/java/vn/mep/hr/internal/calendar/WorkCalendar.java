package vn.mep.hr.internal.calendar;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

/**
 * Lịch làm việc của tenant trong một khoảng ngày; thuần Java.
 *
 * @param restDays    ngày nghỉ hằng tuần
 * @param holidays    ngày lễ trong khoảng đã đọc
 * @param hoursPerDay giờ chuẩn của một ngày công
 */
public record WorkCalendar(Set<DayOfWeek> restDays, Set<LocalDate> holidays, BigDecimal hoursPerDay) {

    public DayType typeOf(LocalDate date) {
        if (holidays.contains(date)) {
            return DayType.HOLIDAY;
        }
        return isRestDay(date) ? DayType.REST : DayType.NORMAL;
    }

    /** Ngày nghỉ hằng tuần, kể cả khi trùng ngày lễ. */
    public boolean isRestDay(LocalDate date) {
        return restDays.contains(date.getDayOfWeek());
    }

    /** Các ngày làm việc thường trong khoảng: trừ nghỉ hằng tuần và ngày lễ. */
    public List<LocalDate> workdays(LocalDate from, LocalDate to) {
        return from.datesUntil(to.plusDays(1))
                .filter(date -> typeOf(date) == DayType.NORMAL)
                .toList();
    }

    /** Công chuẩn của tháng theo lịch: trừ ngày nghỉ hằng tuần, tính cả ngày lễ rơi vào ngày làm việc. */
    public long calendarDays(YearMonth month) {
        return month.atDay(1)
                .datesUntil(month.atEndOfMonth().plusDays(1))
                .filter(date -> !isRestDay(date))
                .count();
    }
}
