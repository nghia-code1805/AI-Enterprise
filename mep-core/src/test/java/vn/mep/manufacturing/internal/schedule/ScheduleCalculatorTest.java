package vn.mep.manufacturing.internal.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mep.manufacturing.internal.schedule.ScheduleIssueKind.BEYOND_HORIZON;
import static vn.mep.manufacturing.internal.schedule.ScheduleIssueKind.EXTRA_MACHINES;
import static vn.mep.manufacturing.internal.schedule.ScheduleIssueKind.MACHINE_DOWN;
import static vn.mep.manufacturing.internal.schedule.ScheduleIssueKind.MAINTENANCE_NOT_PLANNED;
import static vn.mep.manufacturing.internal.schedule.ScheduleIssueKind.NO_CAPACITY;
import static vn.mep.manufacturing.internal.schedule.ScheduleIssueKind.NO_STANDARD_TIME;
import static vn.mep.manufacturing.internal.schedule.ScheduleIssueKind.PIN_BEFORE_PREVIOUS;
import static vn.mep.manufacturing.internal.schedule.ScheduleIssueKind.PIN_BEFORE_START;
import static vn.mep.manufacturing.internal.schedule.ScheduleIssueKind.PIN_MOVED;
import static vn.mep.manufacturing.internal.schedule.ScheduleIssueKind.SHORTAGE;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.hr.WorkShift;
import vn.mep.manufacturing.MachineAvailability.Machine;
import vn.mep.manufacturing.MachineAvailability.Stop;
import vn.mep.manufacturing.MachineAvailability.Upkeep;
import vn.mep.manufacturing.internal.schedule.ScheduleCalculator.Input;
import vn.mep.manufacturing.internal.schedule.ScheduleCalculator.Issue;
import vn.mep.manufacturing.internal.schedule.ScheduleCalculator.Job;
import vn.mep.manufacturing.internal.schedule.ScheduleCalculator.Operation;
import vn.mep.manufacturing.internal.schedule.ScheduleCalculator.Placed;
import vn.mep.manufacturing.internal.schedule.ScheduleCalculator.Result;
import vn.mep.manufacturing.internal.workcenter.CenterCalendar;

/**
 * Phép xếp lịch theo số xếp tay ở {@code docs/phases/gd5/data/README.md} mục 12.2–12.5, và đối chiếu với một cách xếp khác theo lưới từng
 * phút trên dữ liệu ngẫu nhiên. Đỏ thì xem lại phép tính, không sửa số.
 */
class ScheduleCalculatorTest {

    private static final Map<UUID, String> NAMES = new HashMap<>();

    /** Số thứ tự của công đoạn đã dựng. */
    private static final Map<UUID, Integer> OPS = new HashMap<>();

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDateTime BASE = LocalDateTime.parse("2027-01-11T08:00");
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("dd/HH:mm");
    private static final WorkShift DAY = new WorkShift(id("HC"), "HC", 480, 1020, 720, 60, true);
    private static final WorkShift NIGHT = new WorkShift(id("DEM"), "DEM", 1320, 1800, 1560, 30, true);

    private final Map<UUID, ScheduleCalculator.Center> centers = new LinkedHashMap<>();
    private final List<Issue> machineIssues = new ArrayList<>();
    private LocalDateTime base = BASE;
    private LocalDate until = LocalDate.parse("2027-01-31");

    // ---- mục 12.2 và 12.3

    @Test
    void threeOrdersOnTwoCentersMatchTheHandMadeSchedule() {
        twoCenters();
        Result result = run(threeOrders(null, null));

        assertThat(lines(result))
                .containsExactlyInAnyOrder(
                        "L1-1 TT1/M1 11/08:00 > 12/10:00 chờ 0",
                        "L1-2 TT2/M3 12/10:00 > 12/17:00 chờ 0",
                        "L2-1 TT1/M2 11/08:00 > 12/15:00 chờ 0",
                        "L2-2 TT2/M3 13/08:00 > 14/10:00 chờ 120",
                        "L3-1 TT2/M3 14/10:00 > 14/15:00 chờ 1080",
                        "L3-2 TT1/M1 14/15:00 > 15/10:00 chờ 0");
        assertThat(orders(result))
                .containsExactly("L1 12/17:00 trễ 0 ở -", "L2 14/10:00 trễ 0 ở TT2", "L3 15/10:00 trễ 1 ở TT2");
        assertThat(result.bottleneck()).isEqualTo(new ScheduleCalculator.Bottleneck(id("TT2"), 1080));
        assertThat(load(result, "TT1", 11, 15)).isEqualTo("960/960 240/720 0/960 120/960 120/960");
        assertThat(load(result, "TT2", 11, 15)).isEqualTo("0/480 360/480 480/480 360/480 0/480");
        assertThat(result.issues()).isEmpty();
        assertThat(machineIssues).isEmpty();
    }

    @Test
    void aPinAndAPriorityBothMakeEveryOrderOnTime() {
        twoCenters();
        String[] expected = {
            "L3-1 TT2/M3 12/08:00 > 12/12:00 chờ 0",
            "L1-1 TT1/M1 11/08:00 > 12/10:00 chờ 0",
            "L1-2 TT2/M3 12/13:00 > 13/10:00 chờ 120",
            "L2-1 TT1/M2 11/08:00 > 12/15:00 chờ 0",
            "L2-2 TT2/M3 13/10:00 > 14/12:00 chờ 240",
            "L3-2 TT1/M1 12/13:00 > 12/17:00 chờ 0"
        };
        Result pinned = run(threeOrders("2027-01-12T08:00", null));
        assertThat(lines(pinned)).containsExactlyInAnyOrder(expected);
        assertThat(pinned.issues()).isEmpty();
        assertThat(pinned.bottleneck()).as("không lệnh nào trễ").isNull();
        assertThat(pinned.operations().stream().filter(Placed::pinned)).hasSize(1);

        assertThat(lines(run(threeOrders(null, 1)))).containsExactlyInAnyOrder(expected);
    }

    // ---- mục 12.4

    @Test
    void aNightShiftRunsAcrossSundayAndItsHoursBelongToTheDayItStarts() {
        WorkShift[] night = {NIGHT};
        base = LocalDateTime.parse("2027-01-16T20:00");
        center("TT3", 1, "100", calendar(Set.of(), night));
        Result closed = run(List.of(job("X", 1, "2027-01-16", "2027-01-20", op(1, "TT3", "10"))));
        assertThat(lines(closed)).containsExactly("X-1 TT3/- 16/22:00 > 19/00:30 chờ 0");
        assertThat(load(closed, "TT3", 16, 18)).isEqualTo("450/450 150/450");

        centers.clear();
        center("TT3", 1, "100", calendar(Set.of(LocalDate.parse("2027-01-17")), night));
        Result open = run(List.of(job("X", 1, "2027-01-16", "2027-01-20", op(1, "TT3", "10"))));
        assertThat(lines(open)).containsExactly("X-1 TT3/- 16/22:00 > 18/00:30 chờ 0");
        assertThat(load(open, "TT3", 16, 18)).isEqualTo("450/450 150/450 0/450");
    }

    /** Lịch lập lúc 03:00: ca đêm bắt đầu hôm trước vẫn còn làm. */
    @Test
    void theShiftThatStartedYesterdayIsStillUsable() {
        base = LocalDateTime.parse("2027-01-13T03:00");
        center("TT3", 1, "100", calendar(Set.of(), NIGHT));
        Result result = run(List.of(job("X", 1, "2027-01-10", "2027-01-20", op(1, "TT3", "4"))));
        assertThat(lines(result)).containsExactly("X-1 TT3/- 13/03:00 > 13/23:00 chờ 0");
        assertThat(load(result, "TT3", 12, 13)).isEqualTo("180/180 60/450");
    }

    // ---- mục 12.5 và số còn phải làm

    @Test
    void remainingQuantityFollowsWhatThePreviousOperationWillDeliver() {
        center("TT1", 1, "100", calendar(Set.of(), DAY));
        Job job = job("L", 100, "2027-01-11", "2027-01-20", op(1, "TT1", "0.01", 60, 3), op(2, "TT1", "0.01", 50, 2));
        Result result = run(List.of(job));
        assertThat(result.operations())
                .extracting(line -> line.quantity().intValueExact())
                .containsExactly(40, 48);
        assertThat(result.orders().getFirst().shortage()).isEqualByComparingTo("2");
        assertThat(kinds(result)).containsExactly(SHORTAGE);
        assertThat(result.issues().getFirst().message()).isEqualTo("Lệnh L sẽ thiếu 2 vì có hàng hỏng.");

        assertThat(run(List.of(job("XONG", 100, "2027-01-11", "2027-01-20", op(1, "TT1", "1", 100, 0))))
                        .orders())
                .as("không còn việc thì không lên lịch")
                .isEmpty();
    }

    @Test
    void workAlreadyStartedKeepsItsMachineBeforeMoreUrgentOrders() {
        center("TT1", 1, "100", calendar(Set.of(), DAY));
        Result result = run(List.of(
                job("GAP", 1, "2027-01-11", "2027-01-11", op(1, "TT1", "2")),
                job("DO", 10, "2027-01-20", "2027-02-20", op(1, "TT1", "1", 7, 0))));
        assertThat(lines(result))
                .containsExactlyInAnyOrder(
                        "DO-1 TT1/- 11/08:00 > 11/11:00 chờ 0", "GAP-1 TT1/- 11/11:00 > 11/14:00 chờ 180");
    }

    // ---- ghim

    @Test
    void aPinIsMovedWhenTheMachineIsBusyOrClosedAndSaysSo() {
        center("TT1", 1, "100", calendar(Set.of(), DAY));
        Result result = run(List.of(
                job("A", 1, "2027-01-11", "2027-01-20", pinned(op(1, "TT1", "2"), "2027-01-11T09:00")),
                job("B", 1, "2027-01-11", "2027-01-20", pinned(op(1, "TT1", "2"), "2027-01-11T10:00")),
                job("C", 1, "2027-01-11", "2027-01-20", pinned(op(1, "TT1", "1"), "2027-01-12T20:00")),
                job("D", 1, "2027-01-11", "2027-01-20", pinned(op(1, "TT1", "1"), "2027-01-04T08:00")),
                job("E", 1, "2027-01-15", "2027-01-20", pinned(op(1, "TT1", "1"), "2027-01-14T08:00"))));
        assertThat(lines(result))
                .containsExactlyInAnyOrder(
                        "A-1 TT1/- 11/09:00 > 11/11:00 chờ 0",
                        "B-1 TT1/- 11/11:00 > 11/14:00 chờ 60",
                        "C-1 TT1/- 13/08:00 > 13/09:00 chờ 0",
                        "D-1 TT1/- 11/08:00 > 11/09:00 chờ 0",
                        "E-1 TT1/- 14/08:00 > 14/09:00 chờ 0");
        assertThat(result.issues())
                .extracting(issue -> name(issue.orderId()) + " " + issue.kind())
                .containsExactlyInAnyOrder("B " + PIN_MOVED, "C " + PIN_MOVED, "E " + PIN_BEFORE_START);
    }

    @Test
    void aPinBeforeThePreviousOperationIsKeptAndReported() {
        center("TT1", 1, "100", calendar(Set.of(), DAY));
        center("TT2", 1, "100", calendar(Set.of(), DAY));
        Result result = run(List.of(job(
                "A",
                1,
                "2027-01-11",
                "2027-01-20",
                op(1, "TT1", "8"),
                pinned(op(2, "TT2", "1"), "2027-01-11T10:00"),
                op(3, "TT2", "1"))));
        assertThat(lines(result))
                .containsExactly(
                        "A-1 TT1/- 11/08:00 > 11/17:00 chờ 0",
                        "A-2 TT2/- 11/10:00 > 11/11:00 chờ 0",
                        "A-3 TT2/- 12/08:00 > 12/09:00 chờ 0");
        assertThat(kinds(result)).containsExactly(PIN_BEFORE_PREVIOUS);
    }

    // ---- không xếp được

    @Test
    void whatCannotBeScheduledIsReportedAndOthersStillGetTimes() {
        until = LocalDate.parse("2027-01-12");
        center("TT1", 1, "100", calendar(Set.of(), DAY));
        Result result = run(List.of(
                job("VUA", 1, "2027-01-11", "2027-01-11", op(1, "TT1", "12")),
                job("CHO", 1, "2027-01-11", "2027-01-12", op(1, "TT1", "8"), op(2, "TT1", "1")),
                job("DAI", 1, "2027-01-11", "2027-01-30", op(1, "TT1", "17")),
                job("THIEU", 1, "2027-01-11", "2027-01-12", op(1, "TT9", "1"), op(2, "TT1", "1")),
                job("KHONG", 1, "2027-01-11", "2027-01-12", op(1, "TT9", "0"), op(2, "TT1", "1"))));
        assertThat(lines(result))
                .containsExactlyInAnyOrder(
                        "VUA-1 TT1/- 11/08:00 > 12/12:00 chờ 0",
                        "KHONG-1 TT9/- 11/08:00 > 11/08:00 chờ 0",
                        "KHONG-2 TT1/- 12/13:00 > 12/14:00 chờ 720");
        assertThat(orders(result))
                .containsExactlyInAnyOrder(
                        "VUA 12/12:00 trễ 1 ở -",
                        "CHO - trễ ? ở TT1",
                        "DAI - không trễ ở -",
                        "THIEU - không trễ ở -",
                        "KHONG 12/14:00 trễ 0 ở TT1");
        assertThat(result.bottleneck()).isEqualTo(new ScheduleCalculator.Bottleneck(id("TT1"), 960));
        assertThat(result.issues())
                .extracting(issue -> name(issue.orderId()) + " " + issue.kind())
                .containsExactlyInAnyOrder(
                        "CHO " + BEYOND_HORIZON,
                        "DAI " + BEYOND_HORIZON,
                        "THIEU " + NO_CAPACITY,
                        "KHONG " + NO_STANDARD_TIME);
    }

    /** Xong đúng 24 giờ của ngày hạn thì chưa trễ. */
    @Test
    void finishingAtMidnightIsStillTheSameDay() {
        center("TT1", 1, "100", calendar(Set.of(), new WorkShift(id("C"), "C", 960, 1440, null, 0, true)));
        Result result = run(List.of(job("X", 1, "2027-01-11", "2027-01-11", op(1, "TT1", "8"))));
        assertThat(orders(result)).containsExactly("X 12/00:00 trễ 0 ở -");
    }

    // ---- mục 4.4: máy

    @Test
    void machinesLoseTheirMaintenanceAndDowntimeHours() {
        CenterCalendar calendar = calendar(Set.of(), DAY);
        base = LocalDateTime.parse("2027-01-11T10:00");
        List<Machine> machines = List.of(
                machine("M1", null, new Upkeep("P1", LocalDate.parse("2027-01-11"), new BigDecimal("3"))),
                machine("M2", null, new Upkeep("P2", LocalDate.parse("2027-01-16"), new BigDecimal("10"))),
                machine("M3", new Stop(Instant.EPOCH, instant("2027-01-12T09:30:20"))),
                machine("M4", new Stop(Instant.EPOCH, null)),
                machine("M5", new Stop(Instant.EPOCH, instant("2027-01-11T09:00"))),
                machine("M6", null, new Upkeep("P6", null, BigDecimal.ONE)),
                machine("M7", null, new Upkeep("P7", LocalDate.parse("2027-01-10"), BigDecimal.ONE)),
                machine("M8", null, new Upkeep("P8", LocalDate.parse("2027-01-12"), null)),
                machine("M9", null));
        center("TT1", 8, "100", calendar, machines);

        assertThat(centers.get(id("TT1")).lanes().stream()
                        .map(lane -> lane.equipmentCode() + " "
                                + SHORT.format(lane.time().startOf(0)))
                        .toList())
                .containsExactly(
                        "M1 11/11:00",
                        "M2 11/10:00",
                        "M3 12/09:31",
                        "M4 12/08:00",
                        "M5 12/08:00",
                        "M6 11/10:00",
                        "M7 11/10:00",
                        "M8 11/10:00");
        // Thứ Bảy chỉ có 8 giờ, Chủ nhật nghỉ: 2 giờ còn lại lấn sang sáng thứ Hai.
        WorkTime second = centers.get(id("TT1")).lanes().get(1).time();
        assertThat(second.startOf(second.positionOf(LocalDateTime.parse("2027-01-16T00:00"))))
                .isEqualTo(LocalDateTime.parse("2027-01-18T10:00"));
        assertThat(machineIssues)
                .extracting(Issue::kind)
                .containsExactlyInAnyOrder(
                        EXTRA_MACHINES,
                        MACHINE_DOWN,
                        MACHINE_DOWN,
                        MAINTENANCE_NOT_PLANNED,
                        MAINTENANCE_NOT_PLANNED,
                        MAINTENANCE_NOT_PLANNED);
    }

    // ---- dữ liệu ngẫu nhiên

    @Test
    void randomSchedulesAreValidRepeatableAndEqualToTheMinuteGrid() {
        for (int seed = 0; seed < 60; seed++) {
            Random random = new Random(seed);
            centers.clear();
            until = LocalDate.parse("2027-01-24");
            WorkShift morning = new WorkShift(id("S"), "S", 360, 840, 600, 30, true);
            WorkShift[][] patterns = {{DAY}, {NIGHT}, {morning, NIGHT}};
            for (int c = 0; c < 3; c++) {
                List<Machine> machines = new ArrayList<>();
                for (int m = 0; m < 1 + random.nextInt(2); m++) {
                    machines.add(machine(
                            "M" + c + m,
                            random.nextInt(4) == 0 ? new Stop(Instant.EPOCH, instant("2027-01-12T10:15")) : null,
                            new Upkeep(
                                    "P",
                                    LocalDate.parse("2027-01-12").plusDays(random.nextInt(6)),
                                    BigDecimal.valueOf(random.nextInt(12)))));
                }
                center(
                        "T" + c,
                        1 + random.nextInt(3),
                        List.of("80", "100", "130").get(random.nextInt(3)),
                        calendar(
                                random.nextBoolean() ? Set.of(LocalDate.parse("2027-01-17")) : Set.of(),
                                patterns[random.nextInt(patterns.length)]),
                        machines);
            }
            List<Job> jobs = randomJobs(random);
            Input input = new Input(base, until, centers, jobs);
            Result result = ScheduleCalculator.calculate(input);

            assertThat(ScheduleCalculator.calculate(input))
                    .as("chạy lại ra đúng lịch cũ, lần " + seed)
                    .isEqualTo(result);
            assertValid(result, jobs, seed);
            assertThat(lines(result).stream().sorted().toList())
                    .as("lưới từng phút, lần " + seed)
                    .isEqualTo(new MinuteGrid(jobs).lines());
        }
    }

    /** Quy mô của thiết kế mục 4: 500 lệnh, mỗi lệnh 5 công đoạn, 20 trung tâm, 180 ngày. */
    @Test
    void fiveHundredOrdersAreScheduledWithinFiveSeconds() {
        until = BASE.toLocalDate().plusDays(180);
        for (int c = 0; c < 20; c++) {
            center("T" + c, 3, "90", calendar(Set.of(), DAY));
        }
        Random random = new Random(1);
        List<Job> jobs = new ArrayList<>();
        for (int j = 0; j < 500; j++) {
            Operation[] operations = new Operation[5];
            for (int o = 0; o < 5; o++) {
                operations[o] = op(o + 1, "T" + random.nextInt(20), "0.02");
            }
            jobs.add(job("J" + j, 100 + random.nextInt(400), "2027-01-11", "2027-03-01", operations));
        }
        long started = System.nanoTime();
        Result result = run(jobs);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        assertThat(result.operations()).hasSize(2500);
        assertThat(result.issues()).isEmpty();
    }

    private List<Job> randomJobs(Random random) {
        List<Job> jobs = new ArrayList<>();
        for (int j = 0; j < 14; j++) {
            List<Operation> operations = new ArrayList<>();
            int count = 1 + random.nextInt(4);
            for (int o = 1; o <= count; o++) {
                Operation operation = op(
                        o,
                        "T" + random.nextInt(3),
                        List.of("0.013", "0.05", "0.11", "0").get(random.nextInt(4)),
                        o == 1 && random.nextInt(4) == 0 ? 5 : 0,
                        0);
                operations.add(
                        random.nextInt(8) == 0
                                ? pinned(
                                        operation,
                                        BASE.plusMinutes(random.nextInt(6000)).toString())
                                : operation);
            }
            jobs.add(new Job(
                    id("J" + j),
                    "J" + (char) ('A' + j),
                    BigDecimal.valueOf(20 + random.nextInt(60)),
                    BASE.toLocalDate().plusDays(random.nextInt(5)),
                    BASE.toLocalDate().plusDays(2 + random.nextInt(8)),
                    random.nextInt(5) == 0 ? random.nextInt(3) + 1 : null,
                    operations));
        }
        return jobs;
    }

    private void assertValid(Result result, List<Job> jobs, int seed) {
        Set<String> taken = new HashSet<>();
        for (Placed line : result.operations()) {
            assertThat(line.start()).isAfterOrEqualTo(base);
            if (line.laneNo() == 0) {
                continue;
            }
            WorkTime time = centers.get(line.workCenterId())
                    .lanes()
                    .get(line.laneNo() - 1)
                    .time();
            int from = time.positionOf(line.start());
            assertThat(time.startOf(from)).as("bắt đầu trong giờ mở").isEqualTo(line.start());
            for (LocalDateTime at = line.start(); at.isBefore(line.end()); at = at.plusMinutes(1)) {
                assertThat(taken.add(line.workCenterId() + "/" + line.laneNo() + "/" + at))
                        .as("hai việc một chỗ lúc " + at + ", lần " + seed)
                        .isTrue();
            }
        }
        result.load().forEach(load -> assertThat(load.scheduledMinutes()).isBetween(0, load.availableMinutes()));
        assertThat(result.load().stream()
                        .mapToInt(ScheduleCalculator.Load::scheduledMinutes)
                        .sum())
                .as("tải bằng tổng giờ của các công đoạn")
                .isEqualTo(result.operations().stream()
                        .filter(line -> line.laneNo() > 0)
                        .mapToInt(line -> {
                            WorkTime time = centers.get(line.workCenterId())
                                    .lanes()
                                    .get(line.laneNo() - 1)
                                    .time();
                            return time.positionOf(line.end()) - time.positionOf(line.start());
                        })
                        .sum());
        Set<UUID> reported = result.issues().stream()
                .filter(issue -> issue.kind() == PIN_BEFORE_PREVIOUS)
                .map(Issue::operationId)
                .collect(Collectors.toSet());
        Map<UUID, LocalDateTime> ends = new HashMap<>();
        Map<UUID, Placed> byOperation = new HashMap<>();
        result.operations().forEach(line -> byOperation.put(line.operationId(), line));
        for (Job job : jobs) {
            for (Operation operation : job.operations()) {
                Placed line = byOperation.get(operation.id());
                if (line == null) {
                    continue;
                }
                LocalDateTime previous = ends.getOrDefault(job.orderId(), base);
                if (!reported.contains(operation.id())) {
                    assertThat(line.start())
                            .as("công đoạn trước xong đã, lần " + seed)
                            .isAfterOrEqualTo(previous);
                }
                ends.merge(job.orderId(), line.end(), (a, b) -> a.isBefore(b) ? b : a);
            }
        }
    }

    /** Cách xếp thứ hai: từng phút một, không dùng {@link WorkTime} để tìm chỗ. */
    private final class MinuteGrid {

        private final Map<String, List<LocalDateTime>> free = new HashMap<>();
        private final Map<UUID, String> found = new HashMap<>();
        private final Map<UUID, LocalDateTime> ends = new HashMap<>();
        private final Map<UUID, List<LocalDateTime>> open = new HashMap<>();
        private final List<Job> jobs;

        MinuteGrid(List<Job> jobs) {
            this.jobs = jobs.stream()
                    .sorted(Comparator.comparingInt((Job job) -> {
                                Integer priority = job.priority();
                                return priority == null ? 1000 : priority;
                            })
                            .thenComparing(Job::dueDate)
                            .thenComparing(Job::startDate)
                            .thenComparing(Job::docNo))
                    .toList();
            centers.forEach((center, value) -> {
                open.put(center, minutes(value.open()));
                for (int lane = 0; lane < value.lanes().size(); lane++) {
                    free.put(
                            center + "/" + (lane + 1),
                            minutes(value.lanes().get(lane).time()));
                }
            });
        }

        private List<LocalDateTime> minutes(WorkTime time) {
            List<LocalDateTime> all = new ArrayList<>();
            for (int i = 0; i < time.length(); i++) {
                all.add(time.startOf(i));
            }
            return all;
        }

        List<String> lines() {
            List<Object[]> pins = new ArrayList<>();
            for (Job job : jobs) {
                for (Operation operation : job.operations()) {
                    if (operation.pin() != null && need(job, operation) > 0) {
                        pins.add(new Object[] {job, operation});
                    }
                }
            }
            pins.sort(Comparator.comparing(pair -> ((Operation) pair[1]).pin()));
            pins.forEach(pair -> {
                LocalDateTime pin = ((Operation) pair[1]).pin();
                place((Job) pair[0], (Operation) pair[1], pin, pin);
            });
            for (Job job : jobs) {
                Operation first = job.operations().getFirst();
                if (first.good().signum() > 0 && need(job, first) > 0 && !ends.containsKey(first.id())) {
                    place(job, first, base, base);
                }
            }
            for (Job job : jobs) {
                LocalDateTime start = job.startDate().atStartOfDay();
                LocalDateTime previous = start.isBefore(base) ? base : start;
                boolean broken = false;
                for (Operation operation : job.operations()) {
                    LocalDateTime pin = operation.pin();
                    if (need(job, operation) == 0) {
                        if (!broken) {
                            found.put(operation.id(), text(job, operation, null, previous, previous, 0));
                        }
                        continue;
                    }
                    if (!ends.containsKey(operation.id())) {
                        if (broken || pin != null || !place(job, operation, previous, previous)) {
                            broken = true;
                            continue;
                        }
                    } else if (pin != null) {
                        // Việc đang làm dở thì làm tiếp được ngay từ giờ gốc, kể cả khi lệnh ghi ngày bắt đầu muộn hơn.
                        LocalDateTime ready = operation.good().signum() > 0 ? base : previous;
                        LocalDateTime wanted = pin.isBefore(ready) ? ready : pin;
                        String[] parts = found.get(operation.id()).split("\\|");
                        LocalDateTime at = LocalDateTime.parse(parts[1]);
                        found.put(operation.id(), parts[0] + wait(operation, wanted, at));
                    }
                    LocalDateTime end = ends.get(operation.id());
                    previous = end.isAfter(previous) ? end : previous;
                }
            }
            return found.values().stream()
                    .map(line -> line.split("\\|")[0])
                    .sorted()
                    .toList();
        }

        private int need(Job job, Operation operation) {
            BigDecimal minutes = operation
                    .hoursPerUnit()
                    .multiply(job.quantity().subtract(operation.good()))
                    .multiply(BigDecimal.valueOf(6000));
            int percent =
                    centers.get(operation.workCenterId()).efficiencyPercent().intValueExact();
            int whole = 0;
            while (BigDecimal.valueOf((long) whole * percent).compareTo(minutes) < 0) {
                whole++;
            }
            return whole;
        }

        private long wait(Operation operation, LocalDateTime from, LocalDateTime to) {
            return open.get(operation.workCenterId()).stream()
                    .filter(at -> !at.isBefore(from) && at.isBefore(to))
                    .count();
        }

        private boolean place(Job job, Operation operation, LocalDateTime from, LocalDateTime wanted) {
            int need = need(job, operation);
            List<LocalDateTime> best = null;
            int bestLane = 0;
            int lanes = centers.get(operation.workCenterId()).lanes().size();
            for (int lane = 1; lane <= lanes; lane++) {
                List<LocalDateTime> run = new ArrayList<>();
                for (LocalDateTime at : free.get(operation.workCenterId() + "/" + lane)) {
                    if (at.equals(LocalDateTime.MAX)) {
                        run.clear();
                    } else if (!at.isBefore(from) && run.size() < need) {
                        run.add(at);
                    }
                    if (run.size() == need) {
                        break;
                    }
                }
                if (run.size() == need && (best == null || run.getLast().isBefore(best.getLast()))) {
                    best = run;
                    bestLane = lane;
                }
            }
            if (best == null) {
                return false;
            }
            // Phút đã có việc thay bằng một dấu ngắt, để việc khác không vắt qua nó.
            Set<LocalDateTime> used = new HashSet<>(best);
            free.get(operation.workCenterId() + "/" + bestLane)
                    .replaceAll(at -> used.contains(at) ? LocalDateTime.MAX : at);
            LocalDateTime end = best.getLast().plusMinutes(1);
            ends.put(operation.id(), end);
            found.put(
                    operation.id(),
                    text(
                                    job,
                                    operation,
                                    bestLane,
                                    best.getFirst(),
                                    end,
                                    operation.pin() == null ? wait(operation, wanted, best.getFirst()) : null)
                            + "|" + best.getFirst());
            return true;
        }

        private String text(
                Job job,
                Operation operation,
                @Nullable Integer lane,
                LocalDateTime start,
                LocalDateTime end,
                @Nullable Object wait) {
            String machine = lane == null
                    ? null
                    : centers.get(operation.workCenterId())
                            .lanes()
                            .get(lane - 1)
                            .equipmentCode();
            return line(name(job.orderId()), operation.opNo(), operation.workCenterCode(), machine, start, end)
                    + (wait == null ? "" : wait);
        }
    }

    // ---- dựng dữ liệu

    /** TT1 hai chỗ, hiệu suất 80%, M2 bảo trì 4 giờ ngày 12/01; TT2 một chỗ. */
    private void twoCenters() {
        center(
                "TT1",
                2,
                "80",
                calendar(Set.of(), DAY),
                List.of(
                        machine("M1", null),
                        machine("M2", null, new Upkeep("P1", LocalDate.parse("2027-01-12"), new BigDecimal("4")))));
        center("TT2", 1, "100", calendar(Set.of(), DAY), List.of(machine("M3", null)));
    }

    private static List<Job> threeOrders(@Nullable String thirdPin, @Nullable Integer thirdPriority) {
        Operation first = op(1, "TT2", "0.08");
        return List.of(
                new Job(
                        id("L3"),
                        "L3",
                        BigDecimal.valueOf(50),
                        LocalDate.parse("2027-01-12"),
                        LocalDate.parse("2027-01-14"),
                        thirdPriority,
                        List.of(thirdPin == null ? first : pinned(first, thirdPin), op(2, "TT1", "0.064"))),
                job("L2", 200, "2027-01-11", "2027-01-14", op(1, "TT1", "0.04"), op(2, "TT2", "0.05")),
                job("L1", 100, "2027-01-11", "2027-01-13", op(1, "TT1", "0.08"), op(2, "TT2", "0.06")));
    }

    private void center(String code, int count, String percent, CenterCalendar calendar) {
        center(code, count, percent, calendar, List.of());
    }

    private void center(String code, int count, String percent, CenterCalendar calendar, List<Machine> machines) {
        WorkTime open = WorkTime.of(calendar, base.toLocalDate().minusDays(1), until);
        centers.put(
                id(code),
                new ScheduleCalculator.Center(
                        new BigDecimal(percent),
                        open.startingAt(base),
                        new MachineTimes(id(code), code, open, base, VIETNAM, machineIssues).lanes(count, machines)));
    }

    /** Nghỉ Chủ nhật, trừ các ngày {@code sundays}. */
    private static CenterCalendar calendar(Set<LocalDate> sundays, WorkShift... shifts) {
        Set<LocalDate> off = LocalDate.parse("2027-01-01")
                .datesUntil(LocalDate.parse("2027-03-01"))
                .filter(day -> day.getDayOfWeek() == DayOfWeek.SUNDAY)
                .collect(Collectors.toSet());
        List<WorkShift> usual = Arrays.asList(shifts);
        return new CenterCalendar(usual, sundays.stream().collect(Collectors.toMap(day -> day, day -> usual)), off);
    }

    private static Machine machine(String code, @Nullable Stop stop, Upkeep... upkeeps) {
        return new Machine(id(code), code, id("TT"), List.of(upkeeps), stop);
    }

    private static Job job(String no, int quantity, String start, String due, Operation... operations) {
        return new Job(
                id(no),
                no,
                BigDecimal.valueOf(quantity),
                LocalDate.parse(start),
                LocalDate.parse(due),
                null,
                List.of(operations));
    }

    private static Operation op(int no, String center, String hours) {
        return op(no, center, hours, 0, 0);
    }

    private static Operation op(int no, String center, String hours, int good, int rejected) {
        UUID id = UUID.randomUUID();
        OPS.put(id, no);
        return new Operation(
                id,
                no,
                id(center),
                center,
                new BigDecimal(hours),
                BigDecimal.valueOf(good),
                BigDecimal.valueOf(rejected),
                null);
    }

    private static Operation pinned(Operation operation, String at) {
        return new Operation(
                operation.id(),
                operation.opNo(),
                operation.workCenterId(),
                operation.workCenterCode(),
                operation.hoursPerUnit(),
                operation.good(),
                operation.rejected(),
                LocalDateTime.parse(at));
    }

    private static UUID id(String name) {
        UUID id = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
        NAMES.put(id, name);
        return id;
    }

    private static String name(@Nullable UUID id) {
        return id == null ? "-" : NAMES.getOrDefault(id, "?");
    }

    private static Instant instant(String local) {
        return LocalDateTime.parse(local).atZone(VIETNAM).toInstant();
    }

    // ---- đọc kết quả

    private Result run(List<Job> jobs) {
        return ScheduleCalculator.calculate(new Input(base, until, centers, jobs));
    }

    private static String line(
            String order, int opNo, String center, @Nullable String machine, LocalDateTime start, LocalDateTime end) {
        return order + "-" + opNo + " " + center + "/" + (machine == null ? "-" : machine) + " " + SHORT.format(start)
                + " > " + SHORT.format(end) + " chờ ";
    }

    private List<String> lines(Result result) {
        return result.operations().stream()
                .map(placed -> line(
                                name(placed.orderId()),
                                OPS.getOrDefault(placed.operationId(), 0),
                                name(placed.workCenterId()),
                                placed.equipmentCode(),
                                placed.start(),
                                placed.end())
                        + placed.waitMinutes())
                .toList();
    }

    private static List<String> orders(Result result) {
        return result.orders().stream()
                .map(order -> {
                    LocalDateTime finish = order.finish();
                    return name(order.orderId()) + " " + (finish == null ? "-" : SHORT.format(finish)) + " "
                            + (order.lateDays() == null
                                    ? order.late() ? "trễ ?" : "không trễ"
                                    : "trễ " + order.lateDays())
                            + " ở " + name(order.longestWait());
                })
                .toList();
    }

    private static List<ScheduleIssueKind> kinds(Result result) {
        return result.issues().stream().map(Issue::kind).toList();
    }

    private static String load(Result result, String center, int from, int to) {
        return result.load().stream()
                .filter(load -> load.workCenterId().equals(id(center)))
                .filter(load -> load.day().getDayOfMonth() >= from
                        && load.day().getDayOfMonth() <= to
                        && load.day().getMonthValue() == 1)
                .map(load -> load.scheduledMinutes() + "/" + load.availableMinutes())
                .collect(Collectors.joining(" "));
    }
}
