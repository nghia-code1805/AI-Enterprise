package vn.mep.manufacturing.internal.workcenter;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.hr.WorkShift;
import vn.mep.manufacturing.internal.workcenter.CenterCalendar.OpenTime;

/** Giờ mở cửa theo ca (docs/phases/gd5/data/README.md mục 12). */
class CenterCalendarTest {

    private static final WorkShift DAY = shift("HC", 8 * 60, 17 * 60, 12 * 60, 60);

    /** 22:00–06:00, nghỉ 02:00–02:30. */
    private static final WorkShift NIGHT = shift("DEM", 22 * 60, 30 * 60, 26 * 60, 30);

    private static final LocalDate SATURDAY = LocalDate.of(2027, 1, 16);
    private static final LocalDate SUNDAY = SATURDAY.plusDays(1);

    @Test
    void theBreakSplitsTheDayAndRestDaysAreClosed() {
        CenterCalendar calendar = new CenterCalendar(List.of(DAY), Map.of(), Set.of(SUNDAY));

        assertThat(calendar.windows(SATURDAY))
                .containsExactly(
                        new OpenTime(SATURDAY.atTime(8, 0), SATURDAY.atTime(12, 0)),
                        new OpenTime(SATURDAY.atTime(13, 0), SATURDAY.atTime(17, 0)));
        assertThat(calendar.openMinutes(SATURDAY)).isEqualTo(480);
        assertThat(calendar.windows(SUNDAY)).isEmpty();
        assertThat(calendar.openMinutes(SUNDAY)).isZero();
    }

    @Test
    void theNightShiftBelongsToTheDayItStarts() {
        CenterCalendar calendar = new CenterCalendar(List.of(NIGHT), Map.of(), Set.of(SUNDAY));

        assertThat(calendar.openMinutes(SATURDAY)).isEqualTo(450);
        assertThat(calendar.windows(SATURDAY))
                .containsExactly(
                        new OpenTime(SATURDAY.atTime(22, 0), SUNDAY.atTime(2, 0)),
                        new OpenTime(SUNDAY.atTime(2, 30), SUNDAY.atTime(6, 0)));
        assertThat(calendar.openMinutes(SUNDAY.atTime(0, 0), SUNDAY.atTime(23, 0)))
                .as("sáng Chủ nhật vẫn là ca của thứ Bảy")
                .isEqualTo(330);
    }

    @Test
    void anOwnDayReplacesBothTheShiftsAndTheRestDay() {
        CenterCalendar calendar =
                new CenterCalendar(List.of(DAY), Map.of(SUNDAY, List.of(NIGHT), SATURDAY, List.of()), Set.of(SUNDAY));

        assertThat(calendar.openMinutes(SATURDAY)).isZero();
        assertThat(calendar.openMinutes(SUNDAY)).isEqualTo(450);
    }

    @Test
    void onlyOpenTimeInsideTheRangeCounts() {
        CenterCalendar calendar = new CenterCalendar(List.of(DAY), Map.of(), Set.of(SUNDAY));
        LocalDateTime monday = SUNDAY.plusDays(1).atTime(9, 30);

        assertThat(calendar.openMinutes(SATURDAY.atTime(11, 0), monday))
                .as("thứ Bảy 11–12 và 13–17, thứ Hai 8:00–9:30")
                .isEqualTo(60 + 240 + 90);
        assertThat(calendar.openMinutes(SATURDAY.atTime(12, 0), SATURDAY.atTime(13, 0)))
                .isZero();
    }

    /** docs/phases/gd5/data/README.md mục 13.4. */
    @Test
    void workBelongsToTheShiftThatStartedLastOrStartsWithinTheHour() {
        CenterCalendar calendar = new CenterCalendar(List.of(DAY, NIGHT), Map.of(), Set.of(SUNDAY));

        assertThat(worked(calendar, "2027-01-12T07:10")).isEqualTo("2027-01-12 HC");
        assertThat(worked(calendar, "2027-01-12T17:30")).isEqualTo("2027-01-12 HC");
        assertThat(worked(calendar, "2027-01-12T21:45")).isEqualTo("2027-01-12 DEM");
        assertThat(worked(calendar, "2027-01-13T01:00")).isEqualTo("2027-01-12 DEM");
        assertThat(worked(calendar, "2027-01-13T06:30")).isEqualTo("2027-01-12 DEM");
        assertThat(worked(calendar, "2027-01-13T07:00")).as("đúng 60 phút").isEqualTo("2027-01-13 HC");
        assertThat(worked(calendar, "2027-01-17T08:00")).as("Chủ nhật").isEqualTo("2027-01-17 HC");
    }

    @Test
    void anOwnDayGivesItsShiftsToTheStationToo() {
        CenterCalendar calendar =
                new CenterCalendar(List.of(DAY), Map.of(SATURDAY, List.of(NIGHT), SUNDAY, List.of()), Set.of(SUNDAY));

        assertThat(worked(calendar, "2027-01-16T10:00")).as("ca đêm chưa tới").isEqualTo("2027-01-15 HC");
        assertThat(worked(calendar, "2027-01-16T21:30")).isEqualTo("2027-01-16 DEM");
        assertThat(worked(calendar, "2027-01-17T09:00"))
                .as("khai nghỉ mà vẫn làm")
                .isEqualTo("2027-01-17 HC");
        assertThat(new CenterCalendar(List.of(), Map.of(), Set.of()).shiftAt(SATURDAY.atTime(8, 0)))
                .isEmpty();
    }

    private static String worked(CenterCalendar calendar, String at) {
        return calendar.shiftAt(LocalDateTime.parse(at))
                .map(worked -> worked.date() + " " + worked.shift().code())
                .orElse("");
    }

    @Test
    void overlapsAreSeenAcrossMidnight() {
        WorkShift dawn = shift("SOM", 5 * 60, 13 * 60, null, 0);
        WorkShift morning = shift("SANG", 6 * 60, 14 * 60, null, 0);

        assertThat(CenterCalendar.overlapping(List.of(DAY, NIGHT), List.of(DAY, NIGHT)))
                .isFalse();
        assertThat(CenterCalendar.overlapping(List.of(NIGHT, dawn), List.of(NIGHT, dawn)))
                .as("ca đêm ra lúc 6 giờ, ca sớm vào lúc 5 giờ")
                .isTrue();
        assertThat(CenterCalendar.overlapping(List.of(NIGHT, morning), List.of(NIGHT, morning)))
                .as("nối nhau đúng 6 giờ thì được")
                .isFalse();
        assertThat(CenterCalendar.overlapping(List.of(DAY, morning), List.of())).isTrue();
    }

    private static WorkShift shift(String code, int start, int end, @Nullable Integer pause, int minutes) {
        return new WorkShift(UUID.randomUUID(), code, start, end, pause, minutes, true);
    }
}
