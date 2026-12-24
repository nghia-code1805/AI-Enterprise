package vn.mep.hr.internal.timesheet;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import vn.mep.hr.internal.StaffDirectory.Staff;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.calendar.WorkCalendar;
import vn.mep.hr.internal.calendar.WorkCalendars.ShiftHours;
import vn.mep.hr.internal.leave.LeaveType;

/** Luật của dòng bảng công (thiết kế GĐ 4 mục 4), trên lịch tháng 01/2027: nghỉ Chủ nhật, lễ 01/01. */
class TimesheetRulesTest {

    private static final YearMonth MONTH = YearMonth.of(2027, 1);
    private static final UUID UNIT = UUID.randomUUID();
    private static final UUID EMPLOYEE = UUID.randomUUID();
    private static final ShiftHours NIGHT_SHIFT =
            new ShiftHours(UUID.randomUUID(), BigDecimal.valueOf(8), BigDecimal.valueOf(6), true);
    private static final WorkCalendar CALENDAR =
            new WorkCalendar(Set.of(DayOfWeek.SUNDAY), Set.of(LocalDate.of(2027, 1, 1)), BigDecimal.valueOf(8));

    @ParameterizedTest(name = "ngày {0}: {1} giờ, đêm {2}, thêm {3}+{4}, nghỉ {5} {6} → {7}")
    @CsvSource({
        "4,8,0,0,0,,0,",
        "4,8,8,2,2,,0,",
        "4,4,0,0,0,ANNUAL,0.5,",
        "4,0,0,0,0,UNPAID,1,",
        "4,9,0,0,0,,0,workHours",
        "4,5,0,0,0,ANNUAL,0.5,workHours",
        "4,8,9,0,0,,0,nightHours",
        "4,8,0,10,7,,0,workHours",
        "4,0,0,0,0,,0,workHours",
        "4,-1,0,0,0,,0,workHours",
        "4,8,0,0,0,,0.5,leaveDays",
        "4,0,0,0,0,ANNUAL,0,leaveDays",
        "4,0,0,0,0,ANNUAL,1.5,leaveDays",
        "4,0,0,0,0,HOLIDAY,1,leaveType",
        // Chủ nhật và ngày lễ: mọi giờ làm ở cột làm thêm.
        "3,0,0,8,0,,0,",
        "3,8,0,0,0,,0,workHours",
        "3,0,0,0,0,ANNUAL,1,leaveType",
        "1,0,0,8,0,HOLIDAY,1,",
        "1,0,0,0,0,HOLIDAY,1,",
        "1,8,0,0,0,,0,workHours",
        "1,0,0,0,0,ANNUAL,1,leaveType"
    })
    void hoursAndLeaveOfADay(
            int day,
            BigDecimal work,
            BigDecimal night,
            BigDecimal overtimeDay,
            BigDecimal overtimeNight,
            @Nullable LeaveType leave,
            BigDecimal leaveDays,
            @Nullable String field) {
        var line = new TimesheetLine.Content(
                EMPLOYEE, MONTH.atDay(day), null, work, night, overtimeDay, overtimeNight, leave, leaveDays);

        assertThat(TimesheetRules.ofLines(context(staff(null, null)), List.of(line)))
                .extracting(TimesheetRules.Problem::field)
                .containsExactlyElementsOf(field == null ? List.of() : List.of(field));
    }

    @Test
    void peopleDaysAndShiftsAreChecked() {
        TimesheetLine.Content ok = worked(EMPLOYEE, MONTH.atDay(18));
        assertThat(problems(staff(MONTH.atDay(18), null), ok)).isEmpty();
        assertThat(problems(staff(MONTH.atDay(18), null), worked(EMPLOYEE, MONTH.atDay(16))))
                .as("chưa vào làm")
                .containsExactly("workDate");
        assertThat(problems(staff(null, MONTH.atDay(16)), ok))
                .as("đã nghỉ việc")
                .containsExactly("workDate");
        assertThat(problems(staff(null, null), ok, ok)).as("hai dòng một ngày").containsExactly("workDate");
        assertThat(problems(staff(null, null), worked(EMPLOYEE, LocalDate.of(2027, 2, 1))))
                .containsExactly("workDate");
        assertThat(problems(staff(null, null), worked(UUID.randomUUID(), MONTH.atDay(4))))
                .containsExactly("employeeId");
        Staff elsewhere = new Staff(EMPLOYEE, "NV", UUID.randomUUID(), true, null, null);
        assertThat(problems(elsewhere, ok)).containsExactly("employeeId");
        var unknownShift = new TimesheetLine.Content(
                EMPLOYEE,
                MONTH.atDay(4),
                UUID.randomUUID(),
                BigDecimal.valueOf(8),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                BigDecimal.ZERO);
        assertThat(problems(staff(null, null), unknownShift)).containsExactly("shiftId");
    }

    @Test
    void theLineMatchesTheCalendarTheRequestAndOtherTimesheets() {
        TimesheetLine.Content worked = worked(EMPLOYEE, MONTH.atDay(4));
        TimesheetLine.Content leave = leave(MONTH.atDay(5), LeaveType.ANNUAL, "1");
        var approved = new TimesheetRules.LeaveDay(LeaveType.ANNUAL, BigDecimal.ONE, "DNP-1");

        assertThat(fit(worked, DayType.NORMAL, Map.of(), Map.of())).isEmpty();
        assertThat(fit(worked, DayType.HOLIDAY, Map.of(), Map.of()))
                .as("lịch đổi sau khi lưu")
                .containsExactly("workDate");
        assertThat(fit(worked, DayType.NORMAL, Map.of(), Map.of(worked.key(), "BCC-9")))
                .containsExactly("workDate");
        assertThat(fit(leave, DayType.NORMAL, Map.of(leave.key(), approved), Map.of()))
                .isEmpty();
        assertThat(fit(leave, DayType.NORMAL, Map.of(), Map.of()))
                .as("thiếu đơn")
                .containsExactly("leaveType");
        assertThat(fit(worked, DayType.NORMAL, Map.of(worked.key(), approved), Map.of()))
                .as("đơn cho nghỉ mà bảng công ghi đi làm")
                .containsExactly("leaveType");
        assertThat(fit(
                        leave(MONTH.atDay(5), LeaveType.UNPAID, "1"),
                        DayType.NORMAL,
                        Map.of(leave.key(), approved),
                        Map.of()))
                .containsExactly("leaveType");
    }

    @Test
    void prefillSkipsRestDaysAndTheDaysOutsideEmployment() {
        TimesheetLine.Key half = new TimesheetLine.Key(EMPLOYEE, MONTH.atDay(20));
        TimesheetLine.Key taken = new TimesheetLine.Key(EMPLOYEE, MONTH.atDay(21));
        List<TimesheetLine.Content> lines = TimesheetRules.prefill(
                staff(MONTH.atDay(18), null),
                MONTH,
                CALENDAR,
                NIGHT_SHIFT,
                Map.of(half, new TimesheetRules.LeaveDay(LeaveType.ANNUAL, new BigDecimal("0.5"), "DNP-1")),
                Set.of(taken));

        assertThat(lines)
                .as("12 ngày làm việc từ 18/01, trừ một ngày ở bảng công khác")
                .hasSize(11);
        assertThat(lines)
                .filteredOn(line -> line.key().equals(half))
                .singleElement()
                .satisfies(line -> {
                    assertThat(line.workHours()).isEqualByComparingTo("4");
                    assertThat(line.nightHours()).as("không quá giờ thường").isEqualByComparingTo("4");
                    assertThat(line.leaveType()).isEqualTo(LeaveType.ANNUAL);
                });
        assertThat(TimesheetRules.ofLines(
                        new TimesheetRules.Context(
                                MONTH,
                                CALENDAR,
                                Set.of(UNIT),
                                Map.of(EMPLOYEE, staff(MONTH.atDay(18), null)),
                                Map.of(NIGHT_SHIFT.id(), NIGHT_SHIFT)),
                        lines))
                .as("dòng điền sẵn luôn qua luật của dòng")
                .isEmpty();

        List<TimesheetLine.Content> whole =
                TimesheetRules.prefill(staff(null, null), MONTH, CALENDAR, null, Map.of(), Set.of());
        assertThat(whole).hasSize(26);
        assertThat(whole.get(0).leaveType()).isEqualTo(LeaveType.HOLIDAY);
        assertThat(whole.get(1).workHours()).isEqualByComparingTo("8");
    }

    private static List<String> fit(
            TimesheetLine.Content line,
            DayType stored,
            Map<TimesheetLine.Key, TimesheetRules.LeaveDay> leaves,
            Map<TimesheetLine.Key, String> elsewhere) {
        return TimesheetRules.ofFit(CALENDAR, List.of(line), List.of(stored), leaves, elsewhere).stream()
                .map(TimesheetRules.Problem::field)
                .toList();
    }

    private static List<String> problems(Staff employee, TimesheetLine.Content... lines) {
        return TimesheetRules.ofLines(context(employee), List.of(lines)).stream()
                .map(TimesheetRules.Problem::field)
                .toList();
    }

    private static TimesheetRules.Context context(Staff employee) {
        return new TimesheetRules.Context(MONTH, CALENDAR, Set.of(UNIT), Map.of(EMPLOYEE, employee), Map.of());
    }

    private static Staff staff(@Nullable LocalDate hired, @Nullable LocalDate left) {
        return new Staff(EMPLOYEE, "NV", UNIT, true, hired, left);
    }

    private static TimesheetLine.Content worked(UUID employee, LocalDate date) {
        return new TimesheetLine.Content(
                employee,
                date,
                null,
                BigDecimal.valueOf(8),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                BigDecimal.ZERO);
    }

    private static TimesheetLine.Content leave(LocalDate date, LeaveType type, String days) {
        return new TimesheetLine.Content(
                EMPLOYEE,
                date,
                null,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                type,
                new BigDecimal(days));
    }
}
