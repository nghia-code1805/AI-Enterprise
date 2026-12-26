package vn.mep.manufacturing.internal.workcenter;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import vn.mep.hr.WorkShift;

/**
 * Giờ mở cửa của một trung tâm công việc; thuần Java. Giờ của ca qua đêm thuộc ngày bắt đầu ca.
 *
 * @param shifts  ca thường ngày
 * @param ownDays ngày riêng: thay cả ca thường ngày lẫn lịch nghỉ; danh sách rỗng là nghỉ
 * @param daysOff ngày nghỉ hằng tuần và ngày lễ
 */
public record CenterCalendar(List<WorkShift> shifts, Map<LocalDate, List<WorkShift>> ownDays, Set<LocalDate> daysOff) {

    private static final int DAY = 24 * 60;
    private static final int EARLY_MINUTES = 60;

    /** Một khoảng mở cửa liền mạch, {@code end} không thuộc khoảng. */
    public record OpenTime(LocalDateTime start, LocalDateTime end) {}

    public List<WorkShift> shiftsOn(LocalDate date) {
        List<WorkShift> own = ownDays.get(date);
        if (own != null) {
            return own;
        }
        return daysOff.contains(date) ? List.of() : shifts;
    }

    /** Số phút mở cửa của các ca bắt đầu ở {@code date}, cho một chỗ làm. */
    public int openMinutes(LocalDate date) {
        return shiftsOn(date).stream().mapToInt(WorkShift::workMinutes).sum();
    }

    /** Các khoảng mở cửa của các ca bắt đầu ở {@code date}, theo giờ, đã bỏ nghỉ giữa ca. */
    public List<OpenTime> windows(LocalDate date) {
        List<OpenTime> windows = new ArrayList<>();
        LocalDateTime midnight = date.atStartOfDay();
        for (WorkShift shift : shiftsOn(date)) {
            Integer pause = shift.breakStartMinute();
            if (pause == null || shift.breakMinutes() == 0) {
                add(windows, midnight, shift.startMinute(), shift.endMinute());
            } else {
                add(windows, midnight, shift.startMinute(), pause);
                add(windows, midnight, pause + shift.breakMinutes(), shift.endMinute());
            }
        }
        windows.sort(Comparator.comparing(OpenTime::start));
        return windows;
    }

    /** Số phút mở cửa nằm trong khoảng {@code [from, to)}, cho một chỗ làm. */
    public long openMinutes(LocalDateTime from, LocalDateTime to) {
        long minutes = 0;
        // Ca đêm của hôm trước còn làm sang sáng nay.
        for (LocalDate date = from.toLocalDate().minusDays(1);
                !date.isAfter(to.toLocalDate());
                date = date.plusDays(1)) {
            for (OpenTime open : windows(date)) {
                LocalDateTime start = open.start().isBefore(from) ? from : open.start();
                LocalDateTime end = open.end().isAfter(to) ? to : open.end();
                if (start.isBefore(end)) {
                    minutes += Duration.between(start, end).toMinutes();
                }
            }
        }
        return minutes;
    }

    /** Ca mà một việc bấm ở trạm thuộc về; {@code date} là ngày bắt đầu ca. */
    public record WorkedShift(LocalDate date, WorkShift shift) {}

    /**
     * Ca có giờ bắt đầu gần nhất, không muộn hơn {@code at} cộng 60 phút (ADR 0066): đến sớm tối đa một giờ thì vào ca sắp tới, làm thêm sau ca
     * thì thuộc ca vừa xong. Ngày nghỉ vẫn dùng các ca thường ngày. Lịch phải phủ ngày trước và ngày sau của {@code at}.
     */
    public Optional<WorkedShift> shiftAt(LocalDateTime at) {
        LocalDateTime latest = at.plusMinutes(EARLY_MINUTES);
        return Stream.of(-1, 0, 1)
                .map(at.toLocalDate()::plusDays)
                .flatMap(date -> workedShifts(date).stream().map(shift -> new WorkedShift(date, shift)))
                .filter(worked -> !startOf(worked).isAfter(latest))
                .max(Comparator.comparing(CenterCalendar::startOf));
    }

    private List<WorkShift> workedShifts(LocalDate date) {
        List<WorkShift> own = ownDays.getOrDefault(date, List.of());
        return own.isEmpty() ? shifts : own;
    }

    private static LocalDateTime startOf(WorkedShift worked) {
        return worked.date().atStartOfDay().plusMinutes(worked.shift().startMinute());
    }

    /** Ca của hai ngày liền nhau có chồng giờ không, kể cả ca đêm lấn sang hôm sau. */
    static boolean overlapping(List<WorkShift> day, List<WorkShift> nextDay) {
        for (int i = 0; i < day.size(); i++) {
            WorkShift shift = day.get(i);
            for (int j = i + 1; j < day.size(); j++) {
                if (meets(shift, day.get(j), 0)) {
                    return true;
                }
            }
            if (nextDay.stream().anyMatch(next -> meets(shift, next, DAY))) {
                return true;
            }
        }
        return false;
    }

    private static boolean meets(WorkShift a, WorkShift b, int offset) {
        return a.startMinute() < b.endMinute() + offset && b.startMinute() + offset < a.endMinute();
    }

    private static void add(List<OpenTime> windows, LocalDateTime midnight, int start, int end) {
        if (start < end) {
            windows.add(new OpenTime(midnight.plusMinutes(start), midnight.plusMinutes(end)));
        }
    }
}
