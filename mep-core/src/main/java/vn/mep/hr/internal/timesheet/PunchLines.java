package vn.mep.hr.internal.timesheet;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.calendar.WorkCalendar;
import vn.mep.hr.internal.leave.LeaveType;
import vn.mep.hr.internal.timeclock.PunchedDay;
import vn.mep.platform.kernel.FieldViolation;

/** Đưa công suy ra từ lượt quẹt vào dòng bảng công, và so hai bên (thiết kế GĐ 5 lát 3 mục 5); thuần Java. */
final class PunchLines {

    private PunchLines() {}

    /** Giờ làm thêm người lập xác nhận cho một ngày. */
    record Overtime(TimesheetLine.Key key, BigDecimal dayHours, BigDecimal nightHours) {}

    static TimesheetLine.Key key(PunchedDay day) {
        return new TimesheetLine.Key(day.employeeId(), day.workDate());
    }

    /** Lỗi của các giờ xác nhận: phải là ngày có lượt quẹt, không trùng, không vượt số giờ lượt quẹt cho thấy. */
    static List<FieldViolation> problems(List<PunchedDay> days, List<Overtime> confirmed) {
        Map<TimesheetLine.Key, PunchedDay> byKey = new HashMap<>();
        days.forEach(day -> byKey.put(key(day), day));
        Set<TimesheetLine.Key> seen = new HashSet<>();
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < confirmed.size(); i++) {
            Overtime overtime = confirmed.get(i);
            PunchedDay day = byKey.get(overtime.key());
            String at = "overtime[" + i + "].";
            if (day == null) {
                violations.add(new FieldViolation(
                        at + "workDate", "Ngày này không xét theo lượt quẹt; sửa thẳng dòng bảng công."));
                continue;
            }
            if (!seen.add(overtime.key())) {
                violations.add(new FieldViolation(at + "workDate", "Ngày này đã xác nhận ở dòng trước."));
            }
            exceeds(at + "dayHours", overtime.dayHours(), day.extraDayHours(), violations);
            exceeds(at + "nightHours", overtime.nightHours(), day.extraNightHours(), violations);
        }
        return violations;
    }

    private static void exceeds(String field, BigDecimal value, BigDecimal max, List<FieldViolation> violations) {
        if (value.signum() < 0 || value.compareTo(max) > 0) {
            violations.add(new FieldViolation(
                    field, "Từ 0 tới " + TimesheetRules.plain(max) + " giờ, là số lượt quẹt cho thấy."));
        }
    }

    /**
     * Các dòng mới của bảng công. Ngày xét theo lượt quẹt thì ghi lại giờ thường, ca và ngày nghỉ, giữ giờ làm thêm đang có trừ khi được xác
     * nhận; dòng không còn gì thì bỏ. Dòng khác giữ nguyên, nên gọi lại với cùng dữ liệu cho cùng kết quả.
     */
    static List<TimesheetLine.Content> merge(
            List<TimesheetLine.Content> lines,
            List<PunchedDay> days,
            List<Overtime> confirmed,
            WorkCalendar calendar,
            Map<TimesheetLine.Key, TimesheetRules.LeaveDay> leaves) {
        Map<TimesheetLine.Key, TimesheetLine.Content> merged = new LinkedHashMap<>();
        lines.forEach(line -> merged.put(line.key(), line));
        Map<TimesheetLine.Key, Overtime> overtimes = new HashMap<>();
        for (PunchedDay day : days) {
            TimesheetLine.Content old = merged.get(key(day));
            if (old != null) {
                overtimes.put(key(day), new Overtime(key(day), old.overtimeDayHours(), old.overtimeNightHours()));
            }
        }
        confirmed.forEach(overtime -> overtimes.put(overtime.key(), overtime));
        for (PunchedDay day : days) {
            TimesheetLine.Content line = line(day, overtimes.get(key(day)), calendar, leaves.get(key(day)));
            if (line == null) {
                merged.remove(key(day));
            } else {
                merged.put(key(day), line);
            }
        }
        return List.copyOf(merged.values());
    }

    private static TimesheetLine.@Nullable Content line(
            PunchedDay day,
            @Nullable Overtime overtime,
            WorkCalendar calendar,
            TimesheetRules.@Nullable LeaveDay leave) {
        BigDecimal dayHours = overtime == null ? BigDecimal.ZERO : overtime.dayHours();
        BigDecimal nightHours = overtime == null ? BigDecimal.ZERO : overtime.nightHours();
        LeaveType leaveType = leave == null ? null : leave.type();
        BigDecimal leaveDays = leave == null ? BigDecimal.ZERO : leave.days();
        if (calendar.typeOf(day.workDate()) == DayType.HOLIDAY && !calendar.isRestDay(day.workDate())) {
            leaveType = LeaveType.HOLIDAY;
            leaveDays = BigDecimal.ONE;
        }
        boolean worked = day.workHours().add(dayHours).add(nightHours).signum() > 0;
        if (!worked && leaveType == null) {
            return null;
        }
        UUID shift = worked ? day.shiftId() : null;
        return new TimesheetLine.Content(
                day.employeeId(),
                day.workDate(),
                shift,
                day.workHours(),
                day.nightHours(),
                dayHours,
                nightHours,
                leaveType,
                leaveDays);
    }

    /** Chỗ bảng công khác lượt quẹt, theo từng người. */
    static List<TimesheetCheck> checks(List<PunchedDay> days, Map<TimesheetLine.Key, TimesheetLine.Content> lines) {
        Map<UUID, Integer> mismatched = new LinkedHashMap<>();
        Map<UUID, BigDecimal> notPunched = new LinkedHashMap<>();
        for (PunchedDay day : days) {
            TimesheetLine.Content line = lines.get(key(day));
            BigDecimal work = line == null ? BigDecimal.ZERO : line.workHours();
            if (work.compareTo(day.workHours()) != 0) {
                mismatched.merge(day.employeeId(), 1, Integer::sum);
            }
            if (line != null) {
                BigDecimal excess = positive(line.overtimeDayHours().subtract(day.extraDayHours()))
                        .add(positive(line.overtimeNightHours().subtract(day.extraNightHours())));
                if (excess.signum() > 0) {
                    notPunched.merge(day.employeeId(), excess, BigDecimal::add);
                }
            }
        }
        List<TimesheetCheck> checks = new ArrayList<>();
        mismatched.forEach((employee, count) -> checks.add(new TimesheetCheck(
                TimesheetCheck.Kind.PUNCH_MISMATCH, employee, BigDecimal.valueOf(count), BigDecimal.ZERO)));
        notPunched.forEach((employee, hours) -> checks.add(
                new TimesheetCheck(TimesheetCheck.Kind.OVERTIME_NOT_PUNCHED, employee, hours, BigDecimal.ZERO)));
        return checks;
    }

    private static BigDecimal positive(BigDecimal value) {
        return value.max(BigDecimal.ZERO);
    }
}
