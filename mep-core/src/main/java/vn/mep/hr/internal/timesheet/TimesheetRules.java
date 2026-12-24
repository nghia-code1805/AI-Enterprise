package vn.mep.hr.internal.timesheet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.StaffDirectory.Staff;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.hr.internal.calendar.WorkCalendar;
import vn.mep.hr.internal.calendar.WorkCalendars.ShiftHours;
import vn.mep.hr.internal.leave.LeaveRequest;
import vn.mep.hr.internal.leave.LeaveRules;
import vn.mep.hr.internal.leave.LeaveType;
import vn.mep.platform.kernel.Amounts;

/** Luật của dòng bảng công; thuần Java, không đọc database. */
final class TimesheetRules {

    private static final BigDecimal HOURS_IN_DAY = BigDecimal.valueOf(24);

    private TimesheetRules() {}

    /** Một lỗi của dòng thứ {@code index} (từ 0) trong danh sách. */
    record Problem(int index, String field, String message) {}

    /** Ngày nghỉ theo đơn: loại, phần ngày và số đơn. */
    record LeaveDay(LeaveType type, BigDecimal days, String docNo) {}

    /**
     * Điều kiện để xét dòng.
     *
     * @param units  đơn vị của bảng công và mọi đơn vị bên dưới
     * @param staff  nhân viên của các dòng
     * @param shifts mọi ca của doanh nghiệp
     */
    record Context(
            YearMonth month,
            WorkCalendar calendar,
            Set<UUID> units,
            Map<UUID, Staff> staff,
            Map<UUID, ShiftHours> shifts) {}

    /** Dạng của từng dòng: xét mỗi lần lưu. Chưa xét đơn nghỉ và bảng công khác. */
    static List<Problem> ofLines(Context context, List<TimesheetLine.Content> lines) {
        List<Problem> problems = new ArrayList<>();
        Set<TimesheetLine.Key> seen = new HashSet<>();
        for (int i = 0; i < lines.size(); i++) {
            TimesheetLine.Content line = lines.get(i);
            Staff employee = context.staff().get(line.employeeId());
            if (employee == null) {
                problems.add(new Problem(i, "employeeId", "Không có nhân viên này."));
            } else if (!context.units().contains(employee.orgUnitId())) {
                problems.add(new Problem(i, "employeeId", "Nhân viên thuộc đơn vị khác với đơn vị của bảng công."));
            } else if (!employee.employedOn(line.workDate())) {
                problems.add(new Problem(i, "workDate", "Nhân viên chưa vào làm hoặc đã nghỉ việc ở ngày này."));
            }
            if (!YearMonth.from(line.workDate()).equals(context.month())) {
                problems.add(new Problem(i, "workDate", "Ngày không thuộc tháng của bảng công."));
            } else if (!seen.add(line.key())) {
                problems.add(new Problem(i, "workDate", "Nhân viên đã có dòng khác của ngày này."));
            }
            ShiftHours shift = line.shiftId() == null ? null : context.shifts().get(line.shiftId());
            if (line.shiftId() != null && (shift == null || !shift.active())) {
                problems.add(new Problem(i, "shiftId", "Không có ca này hoặc ca đã ngừng dùng."));
            }
            hours(i, line, context.calendar(), problems);
        }
        return problems;
    }

    private static void hours(int i, TimesheetLine.Content line, WorkCalendar calendar, List<Problem> problems) {
        boolean numbers = number(i, "workHours", line.workHours(), problems)
                & number(i, "nightHours", line.nightHours(), problems)
                & number(i, "overtimeDayHours", line.overtimeDayHours(), problems)
                & number(i, "overtimeNightHours", line.overtimeNightHours(), problems)
                & number(i, "leaveDays", line.leaveDays(), problems);
        if (!numbers) {
            return;
        }
        DayType dayType = calendar.typeOf(line.workDate());
        LeaveType leave = line.leaveType();
        BigDecimal total = line.workHours().add(line.overtimeDayHours()).add(line.overtimeNightHours());
        if (line.nightHours().compareTo(line.workHours()) > 0) {
            problems.add(new Problem(i, "nightHours", "Không quá số giờ thường của ngày."));
        }
        if (total.compareTo(HOURS_IN_DAY) > 0) {
            problems.add(new Problem(i, "workHours", "Tổng giờ thường và giờ làm thêm không quá 24."));
        }
        if (total.signum() == 0 && leave == null) {
            problems.add(new Problem(i, "workHours", "Dòng không có giờ làm cũng không có ngày nghỉ: bỏ dòng này."));
        }
        if (dayType != DayType.NORMAL && line.workHours().signum() > 0) {
            problems.add(new Problem(i, "workHours", "Ngày nghỉ hằng tuần và ngày lễ: ghi giờ làm ở cột làm thêm."));
        }
        if ((leave == null) != (line.leaveDays().signum() == 0)
                || line.leaveDays().compareTo(BigDecimal.ONE) > 0) {
            problems.add(new Problem(i, "leaveDays", "Có loại nghỉ thì số ngày nghỉ lớn hơn 0 và tối đa 1."));
            return;
        }
        if (leave == LeaveType.HOLIDAY && (dayType != DayType.HOLIDAY || calendar.isRestDay(line.workDate()))) {
            problems.add(new Problem(i, "leaveType", "Ngày này không phải ngày lễ rơi vào ngày làm việc."));
        } else if (leave != null && leave != LeaveType.HOLIDAY && dayType != DayType.NORMAL) {
            problems.add(new Problem(i, "leaveType", "Ngày nghỉ hằng tuần và ngày lễ không ghi ngày nghỉ theo đơn."));
        } else if (line.workHours()
                        .add(line.leaveDays().multiply(calendar.hoursPerDay()))
                        .compareTo(calendar.hoursPerDay())
                > 0) {
            problems.add(new Problem(
                    i,
                    "workHours",
                    "Giờ thường cộng ngày nghỉ vượt giờ chuẩn của ngày (" + plain(calendar.hoursPerDay())
                            + " giờ); phần vượt ghi ở cột làm thêm."));
        }
    }

    private static boolean number(int i, String field, BigDecimal value, List<Problem> problems) {
        if (value.signum() < 0 || value.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
            problems.add(new Problem(i, field, "Không âm, tối đa bốn chữ số lẻ."));
            return false;
        }
        return true;
    }

    /** Ngày nghỉ theo từng người và từng ngày của các đơn; {@code calendar} phủ hết khoảng của mọi đơn. */
    static Map<TimesheetLine.Key, LeaveDay> leaveDays(List<LeaveRequest> requests, WorkCalendar calendar) {
        Map<TimesheetLine.Key, LeaveDay> result = new HashMap<>();
        for (LeaveRequest request : requests) {
            LeaveRequest.Content content = request.content();
            String docNo = String.valueOf(request.getDocNo());
            LeaveRules.byDate(content, calendar)
                    .forEach((date, days) -> result.put(
                            new TimesheetLine.Key(content.employeeId(), date),
                            new LeaveDay(content.leaveType(), days, docNo)));
        }
        return result;
    }

    /**
     * Dòng khớp với lịch hiện tại, đơn nghỉ đã duyệt và bảng công khác: xét lúc trình và mỗi lần duyệt.
     *
     * @param dayTypes  loại ngày đang lưu của từng dòng, cùng thứ tự với {@code lines}
     * @param leaves    ngày nghỉ theo đơn, xem {@link #leaveDays}
     * @param elsewhere số bảng công khác đã duyệt đang giữ ngày công
     */
    static List<Problem> ofFit(
            WorkCalendar calendar,
            List<TimesheetLine.Content> lines,
            List<DayType> dayTypes,
            Map<TimesheetLine.Key, LeaveDay> leaves,
            Map<TimesheetLine.Key, String> elsewhere) {
        List<Problem> problems = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            TimesheetLine.Content line = lines.get(i);
            if (calendar.typeOf(line.workDate()) != dayTypes.get(i)) {
                problems.add(new Problem(i, "workDate", "Lịch nghỉ đã đổi sau khi lưu bảng công; lưu lại bảng công."));
            }
            String other = elsewhere.get(line.key());
            if (other != null) {
                problems.add(new Problem(i, "workDate", "Ngày này đã có trên bảng công " + other + " đã duyệt."));
            }
            LeaveDay leave = leaves.get(line.key());
            String message = leaveMismatch(line, leave);
            if (message != null) {
                problems.add(new Problem(i, "leaveType", message));
            }
        }
        return problems;
    }

    private static @Nullable String leaveMismatch(TimesheetLine.Content line, @Nullable LeaveDay leave) {
        boolean needsRequest = line.leaveType() != null && line.leaveType() != LeaveType.HOLIDAY;
        if (leave == null) {
            return needsRequest ? "Chưa có đơn nghỉ đã duyệt cho ngày này." : null;
        }
        if (line.leaveType() == leave.type() && line.leaveDays().compareTo(leave.days()) == 0) {
            return null;
        }
        return "Đơn " + leave.docNo() + " cho nghỉ " + plain(leave.days()) + " ngày loại " + leave.type()
                + "; ghi đúng như đơn, hoặc hủy đơn.";
    }

    /** Dòng điền sẵn của một nhân viên: mỗi ngày làm việc và ngày lễ một dòng, bỏ ngày đã có ở bảng công khác. */
    static List<TimesheetLine.Content> prefill(
            Staff employee,
            YearMonth month,
            WorkCalendar calendar,
            @Nullable ShiftHours shift,
            Map<TimesheetLine.Key, LeaveDay> leaves,
            Set<TimesheetLine.Key> elsewhere) {
        List<TimesheetLine.Content> lines = new ArrayList<>();
        for (int day = 1; day <= month.lengthOfMonth(); day++) {
            LocalDate date = month.atDay(day);
            TimesheetLine.Key key = new TimesheetLine.Key(employee.id(), date);
            if (calendar.isRestDay(date) || !employee.employedOn(date) || elsewhere.contains(key)) {
                continue;
            }
            LeaveDay leave = calendar.typeOf(date) == DayType.HOLIDAY
                    ? new LeaveDay(LeaveType.HOLIDAY, BigDecimal.ONE, "")
                    : leaves.get(key);
            BigDecimal leaveDays = leave == null ? BigDecimal.ZERO : leave.days();
            BigDecimal room = Amounts.quantity(calendar.hoursPerDay().multiply(BigDecimal.ONE.subtract(leaveDays)));
            BigDecimal hours = shift == null ? room : shift.standardHours().min(room);
            BigDecimal night =
                    shift == null ? BigDecimal.ZERO : shift.nightHours().min(hours);
            lines.add(new TimesheetLine.Content(
                    employee.id(),
                    date,
                    shift == null || hours.signum() == 0 ? null : shift.id(),
                    hours,
                    night,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    leave == null ? null : leave.type(),
                    leaveDays));
        }
        return lines;
    }

    static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
