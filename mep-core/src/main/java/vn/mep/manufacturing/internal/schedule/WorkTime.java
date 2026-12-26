package vn.mep.manufacturing.internal.schedule;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import vn.mep.manufacturing.internal.workcenter.CenterCalendar;

/**
 * Giờ làm việc nối liền của một chỗ làm; thuần Java, không đổi. Phút thứ n là phút làm việc thứ n kể từ đầu, đã bỏ giờ nghỉ, ban đêm và
 * giờ bảo trì: một công đoạn dừng qua các khoảng đó rồi làm tiếp nên luôn chiếm một đoạn liền trên trục này.
 */
final class WorkTime {

    /** Một khoảng làm việc liền mạch; {@code day} là ngày bắt đầu ca, có thể trước ngày của {@code start} một ngày. */
    record Span(LocalDate day, LocalDateTime start, LocalDateTime end) {

        int minutes() {
            return Math.toIntExact(Duration.between(start, end).toMinutes());
        }
    }

    private final List<Span> spans;

    /** {@code offsets[i]} là số phút làm việc trước khoảng thứ i; phần tử cuối là tổng. */
    private final int[] offsets;

    WorkTime(List<Span> spans) {
        this.spans = List.copyOf(spans);
        this.offsets = new int[spans.size() + 1];
        for (int i = 0; i < spans.size(); i++) {
            offsets[i + 1] = offsets[i] + spans.get(i).minutes();
        }
    }

    /** Giờ mở cửa của các ca bắt đầu trong {@code [first, last]}; ca bị sửa giờ thành chồng nhau thì phần chồng chỉ tính một lần. */
    static WorkTime of(CenterCalendar calendar, LocalDate first, LocalDate last) {
        List<Span> spans = new ArrayList<>();
        LocalDateTime closed = LocalDateTime.MIN;
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            for (CenterCalendar.OpenTime open : calendar.windows(day)) {
                LocalDateTime start = open.start().isBefore(closed) ? closed : open.start();
                if (start.isBefore(open.end())) {
                    spans.add(new Span(day, start, open.end()));
                    closed = open.end();
                }
            }
        }
        return new WorkTime(spans);
    }

    /** Bỏ phần trước {@code from}. */
    WorkTime startingAt(LocalDateTime from) {
        return without(LocalDateTime.MIN, from);
    }

    /** Bỏ phần nằm trong {@code [from, to)}. */
    WorkTime without(LocalDateTime from, LocalDateTime to) {
        List<Span> left = new ArrayList<>();
        for (Span span : spans) {
            if (!span.end().isAfter(from) || !span.start().isBefore(to)) {
                left.add(span);
                continue;
            }
            if (span.start().isBefore(from)) {
                left.add(new Span(span.day(), span.start(), from));
            }
            if (span.end().isAfter(to)) {
                left.add(new Span(span.day(), to, span.end()));
            }
        }
        return new WorkTime(left);
    }

    /** Bỏ {@code minutes} phút làm việc đầu tiên kể từ các ca của {@code day}; ngày đó không đủ thì lấy tiếp ngày sau. */
    WorkTime withoutFirst(LocalDate day, int minutes) {
        List<Span> left = new ArrayList<>();
        int rest = minutes;
        for (Span span : spans) {
            if (span.day().isBefore(day) || rest == 0) {
                left.add(span);
            } else if (span.minutes() > rest) {
                left.add(new Span(span.day(), span.start().plusMinutes(rest), span.end()));
                rest = 0;
            } else {
                rest -= span.minutes();
            }
        }
        return new WorkTime(left);
    }

    /** Tổng số phút làm việc. */
    int length() {
        return offsets[spans.size()];
    }

    /** Phút làm việc đầu tiên không sớm hơn {@code time}; bằng {@link #length()} khi không còn phút nào. */
    int positionOf(LocalDateTime time) {
        int low = 0;
        int high = spans.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (spans.get(middle).end().isAfter(time)) {
                high = middle;
            } else {
                low = middle + 1;
            }
        }
        if (low == spans.size() || !spans.get(low).start().isBefore(time)) {
            return offsets[low];
        }
        return offsets[low]
                + Math.toIntExact(Duration.between(spans.get(low).start(), time).toMinutes());
    }

    /** Lúc bắt đầu của phút làm việc thứ {@code position}. */
    LocalDateTime startOf(int position) {
        int index = indexOf(position);
        return spans.get(index).start().plusMinutes(position - offsets[index]);
    }

    /** Lúc việc chiếm tới trước phút thứ {@code position} kết thúc: việc hết đúng lúc tan ca thì xong lúc tan ca, không phải sáng hôm sau. */
    LocalDateTime endOf(int position) {
        int index = indexOf(position - 1);
        return spans.get(index).start().plusMinutes(position - offsets[index]);
    }

    /** Số phút của đoạn {@code [from, to)} theo ngày bắt đầu ca. */
    Map<LocalDate, Integer> minutesByDay(int from, int to) {
        Map<LocalDate, Integer> days = new LinkedHashMap<>();
        if (from < to) {
            for (int i = indexOf(from); i < spans.size() && offsets[i] < to; i++) {
                int minutes = Math.min(to, offsets[i + 1]) - Math.max(from, offsets[i]);
                days.merge(spans.get(i).day(), minutes, Integer::sum);
            }
        }
        return days;
    }

    private int indexOf(int position) {
        int low = 0;
        int high = spans.size() - 1;
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (offsets[middle] <= position) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }
}
