package vn.mep.manufacturing.internal.schedule;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.manufacturing.MachineAvailability;
import vn.mep.manufacturing.MachineAvailability.Machine;
import vn.mep.manufacturing.MachineAvailability.Upkeep;

/**
 * Chỗ làm của một trung tâm và giờ dùng được của từng chỗ (thiết kế GĐ 5 lát 6 mục 4.4); thuần Java. Thiết bị thứ nhất theo mã là chỗ làm
 * 1, và cứ thế; chỗ không có thiết bị thì chỉ theo giờ mở cửa.
 */
final class MachineTimes {

    private static final BigDecimal MINUTES_PER_HOUR = BigDecimal.valueOf(60);

    private final UUID workCenterId;
    private final String code;
    private final WorkTime open;
    private final LocalDateTime base;
    private final ZoneId zone;
    private final List<ScheduleCalculator.Issue> issues;

    /**
     * @param open   giờ mở cửa kể cả phần trước giờ gốc của hôm nay: giờ bảo trì tính từ đầu ngày
     * @param issues nơi ghi thêm vấn đề
     */
    MachineTimes(
            UUID workCenterId,
            String code,
            WorkTime open,
            LocalDateTime base,
            ZoneId zone,
            List<ScheduleCalculator.Issue> issues) {
        this.workCenterId = workCenterId;
        this.code = code;
        this.open = open;
        this.base = base;
        this.zone = zone;
        this.issues = issues;
    }

    List<ScheduleCalculator.Lane> lanes(int count, List<Machine> machines) {
        if (machines.size() > count) {
            issue(
                    ScheduleIssueKind.EXTRA_MACHINES,
                    "Trung tâm " + code + " có " + machines.size() + " thiết bị nhưng khai " + count
                            + " chỗ làm: các máy từ " + machines.get(count).code() + " không được xếp việc.");
        }
        List<ScheduleCalculator.Lane> lanes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            lanes.add(
                    i < machines.size()
                            ? new ScheduleCalculator.Lane(
                                    machines.get(i).id(), machines.get(i).code(), usable(machines.get(i)))
                            : new ScheduleCalculator.Lane(null, null, open.startingAt(base)));
        }
        return lanes;
    }

    private WorkTime usable(Machine machine) {
        WorkTime time = open;
        for (Upkeep upkeep : machine.upkeeps()) {
            LocalDate day = upkeep.plannedOn();
            BigDecimal hours = upkeep.hours();
            if (day == null || hours == null || day.isBefore(base.toLocalDate())) {
                issue(
                        ScheduleIssueKind.MAINTENANCE_NOT_PLANNED,
                        "Phiếu bảo trì " + upkeep.orderCode() + " của máy " + machine.code()
                                + (day != null && day.isBefore(base.toLocalDate())
                                        ? " đã quá ngày dự kiến"
                                        : " chưa có ngày hoặc số giờ dự kiến")
                                + " nên chưa trừ vào lịch.");
            } else {
                time = time.withoutFirst(day, minutes(hours));
            }
        }
        MachineAvailability.Stop stop = machine.stop();
        return stop == null
                ? time.startingAt(base)
                : time.startingAt(runningAgain(machine.code(), stop.expectedEndAt()));
    }

    private LocalDateTime runningAgain(String machine, @Nullable Instant expected) {
        if (expected != null) {
            LocalDateTime end = wholeMinute(LocalDateTime.ofInstant(expected, zone));
            if (end.isAfter(base)) {
                return end;
            }
        }
        issue(
                ScheduleIssueKind.MACHINE_DOWN,
                "Máy " + machine + " đang dừng, "
                        + (expected == null ? "chưa có giờ dự kiến chạy lại" : "đã quá giờ dự kiến chạy lại")
                        + ": lịch coi là dừng hết hôm nay.");
        return base.toLocalDate().plusDays(1).atStartOfDay();
    }

    /** Phút tròn đầu tiên không sớm hơn {@code time}. */
    static LocalDateTime wholeMinute(LocalDateTime time) {
        LocalDateTime minute = time.truncatedTo(ChronoUnit.MINUTES);
        return minute.isBefore(time) ? minute.plusMinutes(1) : minute;
    }

    /** Làm tròn lên phút. */
    private static int minutes(BigDecimal hours) {
        BigDecimal[] parts = hours.multiply(MINUTES_PER_HOUR).divideAndRemainder(BigDecimal.ONE);
        int whole = parts[0].min(BigDecimal.valueOf(Integer.MAX_VALUE / 2)).intValue();
        return parts[1].signum() > 0 ? whole + 1 : whole;
    }

    private void issue(ScheduleIssueKind kind, String message) {
        issues.add(new ScheduleCalculator.Issue(kind, null, null, workCenterId, message));
    }
}
