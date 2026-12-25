package vn.mep.hr.internal.timeclock;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.hr.internal.calendar.ShiftTimes;

/**
 * Trường hợp riêng của phép suy ra công (thiết kế GĐ 5 lát 3 mục 4.2, 4.3). Cả tuần mẫu của năm người thì so ở {@code TimeClockIT}. Kết quả
 * viết dạng "giờ thường/giờ đêm/ngoài chuẩn ngày/ngoài chuẩn đêm, điều cần xem".
 */
class PunchCalculatorTest {

    private static final LocalDate DATE = LocalDate.of(2027, 1, 5);
    private static final PunchSetting.Content EXACT = PunchSetting.Content.DEFAULT;
    private static final PunchSetting.Content QUARTER = new PunchSetting.Content(5, 15, 30, 5);
    private static final ShiftTimes DAY = shift("08:00", 540, 60, "12:00", 8, 0);
    private static final ShiftTimes NIGHT = shift("22:00", 480, 0, null, 8, 8);

    @Test
    void withDefaultsEveryMinuteCounts() {
        assertThat(workday(DAY, EXACT, "08:00", "17:00")).isEqualTo("8/0/0/0");
        assertThat(workday(DAY, EXACT, "08:06", "16:57")).isEqualTo("7.85/0/0/0 LATE 6 EARLY_LEAVE 3");
        assertThat(workday(DAY, EXACT, "08:00:59", "17:00:01"))
                .as("giây không tính")
                .isEqualTo("8/0/0/0");
    }

    @Test
    void lunchIsNotDeductedFromSomeoneWhoLeftBeforeIt() {
        assertThat(workday(DAY, QUARTER, "08:00", "12:00")).isEqualTo("4/0/0/0 EARLY_LEAVE 300");
        assertThat(workday(DAY, QUARTER, "08:00", "12:30")).isEqualTo("4/0/0/0 EARLY_LEAVE 270");
        assertThat(workday(DAY, QUARTER, "12:20", "17:00")).isEqualTo("4/0/0/0 LATE 260");
    }

    @Test
    void repeatedPunchesAreOnePunch() {
        assertThat(workday(DAY, EXACT, "08:00", "08:02", "08:04"))
                .as("quẹt nhiều lần lúc vào, quên lúc ra: không phải công 0 giờ")
                .isEqualTo("0/0/0/0 MISSING_PUNCH");
        assertThat(workday(DAY, EXACT, "08:00", "16:58", "17:01"))
                .as("giờ ra là lượt cuối, kể cả khi quẹt lặp")
                .isEqualTo("8/0/0/0");
        assertThat(workday(DAY, EXACT, "08:00")).isEqualTo("0/0/0/0 MISSING_PUNCH");
        assertThat(workday(DAY, EXACT)).isEqualTo("0/0/0/0 NO_PUNCH");
    }

    @Test
    void stayingLateIsOnlyReported() {
        assertThat(workday(DAY, QUARTER, "08:00", "17:29")).as("dưới 30 phút").isEqualTo("8/0/0/0");
        assertThat(workday(DAY, QUARTER, "07:00", "17:44"))
                .as("đến sớm không tính, làm tròn xuống")
                .isEqualTo("8/0/0.5/0 OVERSTAY 30");
        assertThat(workday(DAY, QUARTER, "08:00", "+00:20"))
                .as("quá nửa đêm: 17–22 giờ là ngày, còn lại là đêm")
                .isEqualTo("8/0/5/2.25 OVERSTAY 435");
    }

    @Test
    void aLongShiftHasHoursBeyondTheStandard() {
        ShiftTimes twelve = shift("07:00", 720, 60, "12:00", 8, 0);
        assertThat(workday(twelve, EXACT, "07:00", "19:00")).isEqualTo("8/0/3/0 OVERSTAY 180");
        assertThat(workday(twelve, EXACT, "09:00", "19:00")).isEqualTo("8/0/1/0 LATE 120 OVERSTAY 60");
    }

    @Test
    void nightHoursFollowTheClockAndTheShift() {
        assertThat(workday(NIGHT, QUARTER, "21:55", "+06:02")).isEqualTo("8/8/0/0");
        assertThat(workday(NIGHT, QUARTER, "+00:10", "+07:00")).isEqualTo("5.75/5.75/1/0 LATE 130 OVERSTAY 60");
        ShiftTimes evening = shift("14:00", 600, 60, "18:00", 9, 2);
        assertThat(workday(evening, EXACT, "14:00", "+00:00"))
                .as("ngày công 8 giờ nên giờ thứ chín là ngoài chuẩn")
                .isEqualTo("8/1/0/1 OVERSTAY 60");
    }

    @Test
    void partialLeaveOnlyAsksForTheRemainingHours() {
        assertThat(leave("0.5", QUARTER, "12:58", "17:01")).isEqualTo("4/0/0/0");
        assertThat(leave("0.5", QUARTER, "08:00", "12:00")).isEqualTo("4/0/0/0");
        assertThat(leave("0.5", QUARTER, "13:04", "17:00"))
                .as("muộn 4 phút của nửa ngày vẫn trong mức bỏ qua")
                .isEqualTo("4/0/0/0");
        assertThat(leave("0.5", QUARTER, "13:20", "17:00")).isEqualTo("3.5/0/0/0 LATE 20");
        assertThat(leave("0.5", QUARTER, "08:00", "17:00")).isEqualTo("4/0/4/0 OVERSTAY 240");
        assertThat(leave("0.5", QUARTER)).isEqualTo("0/0/0/0 NO_PUNCH");
        assertThat(leave("1", QUARTER)).isEqualTo("0/0/0/0");
        assertThat(leave("1", QUARTER, "08:00", "17:00")).isEqualTo("0/0/0/0 PUNCH_ON_LEAVE");
    }

    @Test
    void daysOffCountEveryHourPresentWithoutGrace() {
        assertThat(dayOff("08:00", "12:00")).isEqualTo("0/0/4/0 WORKED_ON_DAY_OFF 240");
        assertThat(dayOff("06:50", "17:10")).isEqualTo("0/0/9/0 WORKED_ON_DAY_OFF 540");
        assertThat(dayOff("08:04", "16:58")).isEqualTo("0/0/7.5/0 WORKED_ON_DAY_OFF 450");
        assertThat(dayOff()).isEqualTo("0/0/0/0");
        assertThat(dayOff("08:00")).isEqualTo("0/0/0/0 MISSING_PUNCH");
    }

    @Test
    void whatCannotBeCalculatedIsLeftEmpty() {
        assertThat(workday(DAY, EXACT, "18:00", "21:00")).isEqualTo("0/0/0/0 OUTSIDE_SHIFT");
        assertThat(workday(null, EXACT, "08:00", "17:00")).isEqualTo("0/0/0/0 NO_SHIFT");
        assertThat(workday(shift("08:00", 540, 60, null, 8, 0), EXACT, "08:00", "17:00"))
                .isEqualTo("0/0/0/0 SHIFT_INCOMPLETE");
    }

    private static String workday(@Nullable ShiftTimes shift, PunchSetting.Content setting, String... punches) {
        return calculate(shift, false, BigDecimal.ZERO, setting, punches);
    }

    private static String leave(String days, PunchSetting.Content setting, String... punches) {
        return calculate(DAY, false, new BigDecimal(days), setting, punches);
    }

    private static String dayOff(String... punches) {
        return calculate(DAY, true, BigDecimal.ZERO, QUARTER, punches);
    }

    private static String calculate(
            @Nullable ShiftTimes shift,
            boolean dayOff,
            BigDecimal leaveDays,
            PunchSetting.Content setting,
            String... punches) {
        List<LocalDateTime> times = Stream.of(punches)
                .map(time -> time.startsWith("+")
                        ? DATE.plusDays(1).atTime(LocalTime.parse(time.substring(1)))
                        : DATE.atTime(LocalTime.parse(time)))
                .toList();
        PunchCalculator.Result result = PunchCalculator.calculate(
                new PunchCalculator.Day(DATE, shift, dayOff, leaveDays, BigDecimal.valueOf(8), times), setting);
        String hours = Stream.of(
                        result.workHours(), result.nightHours(), result.extraDayHours(), result.extraNightHours())
                .map(value -> value.stripTrailingZeros().toPlainString())
                .collect(Collectors.joining("/"));
        return hours
                + result.findings().stream()
                        .map(finding ->
                                " " + finding.issue() + (finding.minutes() == null ? "" : " " + finding.minutes()))
                        .collect(Collectors.joining());
    }

    private static ShiftTimes shift(
            String start, int length, int breakMinutes, @Nullable String breakStart, int standard, int night) {
        return new ShiftTimes(
                UUID.randomUUID(),
                "CA",
                LocalTime.parse(start),
                length,
                breakMinutes,
                breakStart == null ? null : LocalTime.parse(breakStart),
                BigDecimal.valueOf(standard),
                BigDecimal.valueOf(night));
    }
}
