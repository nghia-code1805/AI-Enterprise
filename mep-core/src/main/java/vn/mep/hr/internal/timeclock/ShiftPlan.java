package vn.mep.hr.internal.timeclock;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.calendar.ShiftTimes;

/**
 * Ca của từng người trong từng ngày, và lượt quẹt nào thuộc ngày công nào (thiết kế GĐ 5 lát 3 mục 4.1); thuần Java. Ngày không có dòng
 * phân ca thì theo ca mặc định; ngày nghỉ cũng có ca, để xếp được lượt quẹt. Ranh giới giữa hai ngày công là điểm giữa giờ ra của ca hôm
 * trước và giờ vào của ca hôm sau, nên ca đêm và người ở lại qua nửa đêm vẫn nằm trọn trong một ngày.
 */
final class ShiftPlan {

    private final Map<UUID, List<ShiftAssignment>> assignments;
    private final Map<UUID, ShiftTimes> shifts;
    private final @Nullable ShiftTimes defaultShift;

    ShiftPlan(List<ShiftAssignment> assignments, Map<UUID, ShiftTimes> shifts, @Nullable ShiftTimes defaultShift) {
        this.assignments = assignments.stream().collect(Collectors.groupingBy(ShiftAssignment::getEmployeeId));
        this.shifts = shifts;
        this.defaultShift = defaultShift;
    }

    /** Khoảng giờ của một ngày công, từ {@code from} tới trước {@code to}. */
    record Window(LocalDateTime from, LocalDateTime to) {

        boolean contains(LocalDateTime time) {
            return !time.isBefore(from) && time.isBefore(to);
        }
    }

    /** Ca của một người ở {@code date}; trống khi chưa phân ca và không có ca mặc định. */
    @Nullable
    ShiftTimes shiftOn(UUID employeeId, LocalDate date) {
        return assignments.getOrDefault(employeeId, List.of()).stream()
                .filter(assignment -> assignment.covers(date))
                .findFirst()
                .map(assignment -> shifts.get(assignment.getShiftId()))
                .orElse(defaultShift);
    }

    /** Khoảng giờ của ngày công {@code date}; trống khi ngày đó không có ca. */
    @Nullable
    Window windowOf(UUID employeeId, LocalDate date) {
        ShiftTimes shift = shiftOn(employeeId, date);
        if (shift == null) {
            return null;
        }
        ShiftTimes before = shiftOn(employeeId, date.minusDays(1));
        ShiftTimes after = shiftOn(employeeId, date.plusDays(1));
        return new Window(
                middle((before == null ? shift : before).endOn(date.minusDays(1)), shift.startOn(date)),
                middle(shift.endOn(date), (after == null ? shift : after).startOn(date.plusDays(1))));
    }

    /** Như {@link #windowOf}; ngày không có ca thì là ngày theo lịch. */
    Window dayOf(UUID employeeId, LocalDate date) {
        Window window = windowOf(employeeId, date);
        return window == null ? new Window(date.atStartOfDay(), date.plusDays(1).atStartOfDay()) : window;
    }

    /** Ngày công của một lượt quẹt; không có ca thì là ngày theo lịch. */
    LocalDate workDateOf(UUID employeeId, LocalDateTime time) {
        LocalDate day = time.toLocalDate();
        for (LocalDate date : List.of(day, day.minusDays(1), day.plusDays(1))) {
            Window window = windowOf(employeeId, date);
            if (window != null && window.contains(time)) {
                return date;
            }
        }
        return day;
    }

    private static LocalDateTime middle(LocalDateTime end, LocalDateTime start) {
        return end.plusSeconds(Duration.between(end, start).toSeconds() / 2);
    }
}
