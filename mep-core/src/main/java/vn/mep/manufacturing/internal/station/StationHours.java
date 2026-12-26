package vn.mep.manufacturing.internal.station;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Giờ công, giờ máy của các dòng việc (thiết kế GĐ 5 lát 7 mục 7), thuần Java, tính bằng phút. Số tính tay ở
 * {@code docs/phases/gd5/data/README.md} mục 13.2: test đỏ thì xem lại phép tính, không sửa số.
 */
final class StationHours {

    /** Khoảng phút {@code [from, to)}, đếm từ một mốc chung. */
    record Span(long from, long to) {

        long minutes() {
            return Math.max(0, to - from);
        }
    }

    /**
     * Một dòng việc đã có giờ kết thúc.
     *
     * @param machineId trống khi trung tâm chưa khai máy: không có giờ máy
     * @param pause     giờ nghỉ của ca; trống khi ca không nghỉ hoặc chưa khai giờ nghỉ
     */
    record Work(
            UUID id,
            @Nullable UUID machineId,
            Span span,
            @Nullable Span pause) {}

    /** Số phút của một dòng. */
    record Minutes(long labor, long machine) {}

    private StationHours() {}

    /**
     * @param works mọi dòng việc trên các máy liên quan, kể cả của ca khác: phút đã tính cho người bắt đầu trước thì không tính lại
     * @param stops lúc dừng của từng máy
     */
    static Map<UUID, Minutes> of(List<Work> works, Map<UUID, List<Span>> stops) {
        Map<UUID, Minutes> minutes = new HashMap<>();
        for (Work work : works) {
            minutes.put(work.id(), new Minutes(total(present(work)), 0));
        }
        works.stream()
                .filter(work -> work.machineId() != null)
                .collect(Collectors.groupingBy(Work::machineId))
                .forEach((machineId, onMachine) -> {
                    List<Span> taken = new ArrayList<>(stops.getOrDefault(machineId, List.of()));
                    onMachine.stream()
                            .sorted(Comparator.<Work>comparingLong(
                                            work -> work.span().from())
                                    .thenComparing(Work::id))
                            .forEach(work -> {
                                List<Span> running = present(work);
                                for (Span other : taken) {
                                    running = without(running, other);
                                }
                                taken.addAll(running);
                                long machine = total(running);
                                minutes.computeIfPresent(work.id(), (id, own) -> new Minutes(own.labor(), machine));
                            });
                });
        return minutes;
    }

    private static List<Span> present(Work work) {
        List<Span> whole = List.of(work.span());
        return work.pause() == null ? whole : without(whole, work.pause());
    }

    private static List<Span> without(List<Span> spans, Span removed) {
        List<Span> left = new ArrayList<>();
        for (Span span : spans) {
            Span before = new Span(span.from(), Math.min(span.to(), removed.from()));
            Span after = new Span(Math.max(span.from(), removed.to()), span.to());
            if (removed.minutes() == 0 || removed.to() <= span.from() || removed.from() >= span.to()) {
                left.add(span);
                continue;
            }
            if (before.minutes() > 0) {
                left.add(before);
            }
            if (after.minutes() > 0) {
                left.add(after);
            }
        }
        return left;
    }

    private static long total(List<Span> spans) {
        return spans.stream().mapToLong(Span::minutes).sum();
    }
}
