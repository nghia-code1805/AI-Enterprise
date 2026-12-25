package vn.mep.hr.internal.timeclock;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mep.hr.internal.calendar.ShiftTimes;

/** Lượt quẹt thuộc ngày công nào (thiết kế GĐ 5 lát 3 mục 4.1): ranh giới là điểm giữa hai ca liền nhau. */
class ShiftPlanTest {

    private static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);
    private static final ShiftTimes DAY = shift("HC", 8, 9 * 60);
    private static final ShiftTimes AFTERNOON = shift("C2", 14, 8 * 60);
    private static final ShiftTimes NIGHT = shift("C3", 22, 8 * 60);
    private static final Map<UUID, ShiftTimes> SHIFTS =
            Map.of(DAY.id(), DAY, AFTERNOON.id(), AFTERNOON, NIGHT.id(), NIGHT);

    private final UUID worker = UUID.randomUUID();

    @Test
    void dayShiftKeepsPeopleWhoStayPastMidnight() {
        ShiftPlan plan = new ShiftPlan(List.of(), SHIFTS, DAY);
        // Ra 17:00, vào 08:00 hôm sau: ranh giới 00:30.
        assertThat(plan.workDateOf(worker, at(5, 0, 29))).isEqualTo(MONDAY);
        assertThat(plan.workDateOf(worker, at(5, 0, 30))).isEqualTo(MONDAY.plusDays(1));
    }

    @Test
    void nightShiftOwnsTheNextMorning() {
        ShiftPlan plan = new ShiftPlan(List.of(new ShiftAssignment(worker, NIGHT.id(), MONDAY, null)), SHIFTS, DAY);
        assertThat(plan.workDateOf(worker, at(4, 21, 50))).isEqualTo(MONDAY);
        assertThat(plan.workDateOf(worker, at(5, 6, 5))).isEqualTo(MONDAY);
        assertThat(plan.workDateOf(worker, at(5, 13, 59))).isEqualTo(MONDAY);
        assertThat(plan.workDateOf(worker, at(5, 14, 0))).isEqualTo(MONDAY.plusDays(1));
        assertThat(plan.workDateOf(UUID.randomUUID(), at(5, 6, 5)))
                .as("người khác vẫn theo ca mặc định")
                .isEqualTo(MONDAY.plusDays(1));
    }

    @Test
    void changingFromAfternoonToNightMovesTheBoundary() {
        ShiftPlan plan = new ShiftPlan(
                List.of(
                        new ShiftAssignment(worker, AFTERNOON.id(), MONDAY, MONDAY),
                        new ShiftAssignment(worker, NIGHT.id(), MONDAY.plusDays(1), null)),
                SHIFTS,
                DAY);
        // Ra 22:00 thứ Hai, vào 22:00 thứ Ba: ranh giới 10:00 thứ Ba.
        assertThat(plan.workDateOf(worker, at(5, 9, 59))).isEqualTo(MONDAY);
        assertThat(plan.workDateOf(worker, at(5, 10, 0))).isEqualTo(MONDAY.plusDays(1));
    }

    @Test
    void withoutAnyShiftTheCalendarDayCounts() {
        ShiftPlan plan = new ShiftPlan(List.of(), Map.of(), null);
        assertThat(plan.windowOf(worker, MONDAY)).isNull();
        assertThat(plan.workDateOf(worker, at(5, 0, 5))).isEqualTo(MONDAY.plusDays(1));
    }

    private static LocalDateTime at(int day, int hour, int minute) {
        return LocalDateTime.of(2027, 1, day, hour, minute);
    }

    private static ShiftTimes shift(String code, int hour, int minutes) {
        return new ShiftTimes(
                UUID.randomUUID(),
                code,
                LocalTime.of(hour, 0),
                minutes,
                0,
                null,
                BigDecimal.valueOf(8),
                BigDecimal.ZERO);
    }
}
