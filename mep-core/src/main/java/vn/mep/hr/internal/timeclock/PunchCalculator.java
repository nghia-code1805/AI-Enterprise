package vn.mep.hr.internal.timeclock;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.calendar.NightHours;
import vn.mep.hr.internal.calendar.ShiftTimes;
import vn.mep.hr.internal.timeclock.PunchFinding.PunchIssue;
import vn.mep.platform.kernel.Amounts;

/**
 * Suy ra giờ công của một người trong một ngày từ các lượt quẹt (thiết kế GĐ 5 lát 3 mục 4.2, 4.3); thuần Java, đối chiếu với số tính độc
 * lập ở {@code docs/phases/gd5/data/README.md} mục 9. Mọi mốc tính bằng phút kể từ 0 giờ của ngày công, nên ca đêm đi quá 1440.
 */
final class PunchCalculator {

    private static final BigDecimal MINUTES_IN_HOUR = BigDecimal.valueOf(60);

    private PunchCalculator() {}

    /**
     * Một ngày cần tính.
     *
     * @param shift       trống khi người đó không có ca
     * @param dayOff      ngày nghỉ hằng tuần hoặc ngày lễ
     * @param leaveDays   phần ngày nghỉ theo đơn, từ 0 đến 1
     * @param hoursPerDay giờ chuẩn của một ngày công
     * @param punches     lượt còn hiệu lực của ngày công, theo giờ tăng dần
     */
    record Day(
            LocalDate date,
            @Nullable ShiftTimes shift,
            boolean dayOff,
            BigDecimal leaveDays,
            BigDecimal hoursPerDay,
            List<LocalDateTime> punches) {}

    /** Giờ suy ra; mọi số là 0 khi ngày đó không chắc. */
    record Result(
            BigDecimal workHours,
            BigDecimal nightHours,
            BigDecimal extraDayHours,
            BigDecimal extraNightHours,
            List<PunchFinding> findings) {}

    static Result calculate(Day day, PunchSetting.Content setting) {
        boolean fullLeave = !day.dayOff() && day.leaveDays().compareTo(BigDecimal.ONE) >= 0;
        if (day.punches().isEmpty()) {
            return day.dayOff() || fullLeave ? nothing() : uncertain(PunchIssue.NO_PUNCH);
        }
        if (fullLeave) {
            return uncertain(PunchIssue.PUNCH_ON_LEAVE);
        }
        ShiftTimes shift = day.shift();
        if (shift == null) {
            return uncertain(PunchIssue.NO_SHIFT);
        }
        if (shift.breakMinutes() > 0 && shift.breakStart() == null) {
            return uncertain(PunchIssue.SHIFT_INCOMPLETE);
        }
        if (distinct(day.punches(), setting.duplicateMinutes()) < 2) {
            return uncertain(PunchIssue.MISSING_PUNCH);
        }
        int first = minuteOf(day.date(), day.punches().getFirst());
        int last = minuteOf(day.date(), day.punches().getLast());
        return day.dayOff() ? dayOff(shift, first, last, setting) : workday(day, shift, first, last, setting);
    }

    /** Mọi giờ có mặt, trừ nghỉ giữa ca, là giờ ngoài chuẩn; không áp mức bỏ qua. */
    private static Result dayOff(ShiftTimes shift, int first, int last, PunchSetting.Content setting) {
        int step = setting.roundingMinutes();
        int from = shift.startMinute() + up(first - shift.startMinute(), step);
        int to = shift.endMinute() + down(last - shift.endMinute(), step);
        List<Integer> extra = present(from, to, shift);
        return result(0, 0, extra, setting, PunchIssue.WORKED_ON_DAY_OFF, List.of());
    }

    private static Result workday(Day day, ShiftTimes shift, int first, int last, PunchSetting.Content setting) {
        int start = shift.startMinute();
        int end = shift.endMinute();
        if (last <= start || first >= end) {
            return uncertain(PunchIssue.OUTSIDE_SHIFT);
        }
        int step = setting.roundingMinutes();
        int late = Math.max(0, first - start);
        int early = Math.max(0, end - last);
        List<PunchFinding> findings = new ArrayList<>();
        BigDecimal room = day.hoursPerDay().multiply(BigDecimal.ONE.subtract(day.leaveDays()));
        int target = minutes(shift.standardHours().min(room));

        List<Integer> inShift;
        int normal;
        if (day.leaveDays().signum() > 0) {
            // Nghỉ một phần ngày: đơn không ghi nghỉ đầu hay cuối ca, nên chỉ xét phần còn thiếu so với phần ngày phải
            // làm.
            inShift = present(start + late, end - early, shift);
            int missing = target - inShift.size();
            if (missing > setting.graceMinutes()) {
                findings.add(new PunchFinding(late >= early ? PunchIssue.LATE : PunchIssue.EARLY_LEAVE, missing));
                normal = Math.max(0, target - up(missing, step));
            } else {
                normal = target;
            }
        } else {
            boolean isLate = late > setting.graceMinutes();
            boolean isEarly = early > setting.graceMinutes();
            if (isLate) {
                findings.add(new PunchFinding(PunchIssue.LATE, late));
            }
            if (isEarly) {
                findings.add(new PunchFinding(PunchIssue.EARLY_LEAVE, early));
            }
            inShift = present(start + (isLate ? up(late, step) : 0), end - (isEarly ? up(early, step) : 0), shift);
            normal = Math.min(target, inShift.size());
        }
        List<Integer> extra = new ArrayList<>(inShift.subList(Math.min(target, inShift.size()), inShift.size()));
        if (last > end) {
            IntStream.range(end, end + down(last - end, step)).forEach(extra::add);
        }
        int night = Math.min(nights(inShift.subList(0, Math.min(normal, inShift.size()))), minutes(shift.nightHours()));
        return result(normal, night, extra, setting, PunchIssue.OVERSTAY, findings);
    }

    private static Result result(
            int normal,
            int night,
            List<Integer> extra,
            PunchSetting.Content setting,
            PunchIssue extraIssue,
            List<PunchFinding> findings) {
        List<PunchFinding> all = new ArrayList<>(findings);
        boolean counts = !extra.isEmpty() && extra.size() >= setting.overtimeMinMinutes();
        if (counts) {
            all.add(new PunchFinding(extraIssue, extra.size()));
        }
        int extraNight = counts ? nights(extra) : 0;
        int extraDay = counts ? extra.size() - extraNight : 0;
        return new Result(hours(normal), hours(night), hours(extraDay), hours(extraNight), List.copyOf(all));
    }

    private static Result nothing() {
        return result(0, 0, List.of(), PunchSetting.Content.DEFAULT, PunchIssue.OVERSTAY, List.of());
    }

    private static Result uncertain(PunchIssue issue) {
        return result(
                0,
                0,
                List.of(),
                PunchSetting.Content.DEFAULT,
                PunchIssue.OVERSTAY,
                List.of(new PunchFinding(issue, null)));
    }

    /** Số lượt sau khi bỏ quẹt lặp: lượt cách lượt được giữ trước đó chưa tới {@code gap} phút thì bỏ. */
    private static int distinct(List<LocalDateTime> punches, int gap) {
        int kept = 0;
        LocalDateTime previous = null;
        for (LocalDateTime punch : punches) {
            if (previous == null || !punch.isBefore(previous.plusMinutes(gap))) {
                kept++;
                previous = punch;
            }
        }
        return kept;
    }

    /** Các phút có mặt trong {@code [from, to)}, trừ nghỉ giữa ca. */
    private static List<Integer> present(int from, int to, ShiftTimes shift) {
        int breakFrom = shift.breakStartMinute();
        IntPredicate onBreak = minute -> minute >= breakFrom && minute < breakFrom + shift.breakMinutes();
        return IntStream.range(from, to).filter(onBreak.negate()).boxed().toList();
    }

    private static int nights(List<Integer> minutes) {
        return (int) minutes.stream().filter(NightHours::isNight).count();
    }

    /** Phút của {@code time} kể từ 0 giờ của {@code date}; bỏ giây như đồng hồ của máy hiện. */
    private static int minuteOf(LocalDate date, LocalDateTime time) {
        return Math.toIntExact(
                Math.floorDiv(Duration.between(date.atStartOfDay(), time).toSeconds(), 60L));
    }

    /** Làm tròn lên theo bước; số âm (đến sớm) cũng về phía muộn hơn. */
    private static int up(int minutes, int step) {
        return Math.ceilDiv(minutes, step) * step;
    }

    private static int down(int minutes, int step) {
        return Math.floorDiv(minutes, step) * step;
    }

    private static int minutes(BigDecimal hours) {
        return hours.multiply(MINUTES_IN_HOUR).intValue();
    }

    private static BigDecimal hours(int minutes) {
        return Amounts.divide(BigDecimal.valueOf(minutes), MINUTES_IN_HOUR, Amounts.QUANTITY_SCALE);
    }
}
