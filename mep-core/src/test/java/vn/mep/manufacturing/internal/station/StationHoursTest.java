package vn.mep.manufacturing.internal.station;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.manufacturing.internal.station.StationHours.Minutes;
import vn.mep.manufacturing.internal.station.StationHours.Span;
import vn.mep.manufacturing.internal.station.StationHours.Work;

/** Giờ công, giờ máy theo số tính tay ở docs/phases/gd5/data/README.md mục 13.2. Đỏ thì xem lại phép tính, không sửa số. */
class StationHoursTest {

    private static final UUID M1 = new UUID(0, 1);
    private static final Span NOON = span("12:00", "13:00");
    private static final Span NIGHT_BREAK = new Span(at("26:00"), at("26:30"));

    @Test
    void theSampleDay() {
        List<Work> works = List.of(
                work(1, span("08:00", "11:30"), NOON),
                work(2, span("09:00", "12:00"), NOON),
                work(3, span("11:30", "15:00"), NOON),
                work(4, span("14:00", "17:30"), NOON),
                work(5, new Span(at("21:45"), at("30:10")), NIGHT_BREAK));

        Map<UUID, Minutes> minutes = StationHours.of(works, Map.of(M1, List.of(span("10:00", "10:30"))));

        assertThat(minutes.get(id(1))).isEqualTo(new Minutes(210, 180));
        assertThat(minutes.get(id(2))).isEqualTo(new Minutes(180, 30));
        assertThat(minutes.get(id(3))).isEqualTo(new Minutes(150, 120));
        assertThat(minutes.get(id(4))).isEqualTo(new Minutes(210, 150));
        assertThat(minutes.get(id(5))).isEqualTo(new Minutes(475, 475));
    }

    @Test
    void aMachineRunsThroughTheBreakOfOneWorkerWhenAnotherIsThere() {
        Map<UUID, Minutes> minutes = StationHours.of(
                List.of(work(1, span("08:00", "17:00"), NOON), work(2, span("11:00", "14:00"), null)), Map.of());

        assertThat(minutes.get(id(1))).isEqualTo(new Minutes(480, 480));
        assertThat(minutes.get(id(2))).as("chỉ giờ nghỉ của người kia").isEqualTo(new Minutes(180, 60));
    }

    @Test
    void workWithoutAMachineHasNoMachineHours() {
        Work bench = new Work(id(1), null, span("08:00", "10:00"), null);
        assertThat(StationHours.of(List.of(bench), Map.of()).get(id(1))).isEqualTo(new Minutes(120, 0));
        assertThat(StationHours.of(List.of(work(2, span("08:00", "08:00"), null)), Map.of())
                        .get(id(2)))
                .isEqualTo(new Minutes(0, 0));
    }

    /** So với cách đếm từng phút: mỗi phút của máy thuộc về người có mặt bắt đầu sớm nhất. */
    @Test
    void agreesWithCountingMinuteByMinute() {
        Random random = new Random(20270112);
        for (int round = 0; round < 300; round++) {
            List<Work> works = new ArrayList<>();
            for (int i = 1; i <= 1 + random.nextInt(6); i++) {
                int from = random.nextInt(200);
                int pause = random.nextInt(200);
                works.add(work(
                        i,
                        new Span(from, from + random.nextInt(120)),
                        random.nextBoolean() ? new Span(pause, pause + 30) : null));
            }
            int stop = random.nextInt(200);
            Span stopped = new Span(stop, stop + random.nextInt(40));

            Map<UUID, Minutes> expected = new HashMap<>();
            works.forEach(work -> expected.put(work.id(), new Minutes(0, 0)));
            for (long minute = 0; minute < 400; minute++) {
                Work first = null;
                for (Work work : works) {
                    boolean here = in(work.span(), minute) && !(work.pause() != null && in(work.pause(), minute));
                    if (!here) {
                        continue;
                    }
                    expected.computeIfPresent(work.id(), (id, own) -> new Minutes(own.labor() + 1, own.machine()));
                    if (first == null || work.span().from() < first.span().from()) {
                        first = work;
                    }
                }
                if (first != null && !in(stopped, minute)) {
                    expected.computeIfPresent(first.id(), (id, own) -> new Minutes(own.labor(), own.machine() + 1));
                }
            }
            assertThat(StationHours.of(works, Map.of(M1, List.of(stopped))))
                    .as("vòng %d: %s dừng %s", round, works, stopped)
                    .isEqualTo(expected);
        }
    }

    private static boolean in(Span span, long minute) {
        return span.from() <= minute && minute < span.to();
    }

    private static Work work(int no, Span span, @Nullable Span pause) {
        return new Work(id(no), M1, span, pause);
    }

    private static UUID id(int no) {
        return new UUID(1, no);
    }

    private static Span span(String from, String to) {
        return new Span(at(from), at(to));
    }

    private static long at(String time) {
        String[] parts = time.split(":");
        return Long.parseLong(parts[0]) * 60 + Long.parseLong(parts[1]);
    }
}
