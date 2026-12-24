package vn.mep.hr.internal.leave;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import vn.mep.hr.internal.calendar.WorkCalendar;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.FieldViolation;

/** Luật của một đơn nghỉ và cách chia số ngày nghỉ ra từng ngày; thuần Java. */
public final class LeaveRules {

    private static final int MAX_SPAN_DAYS = 366;

    private LeaveRules() {}

    /** Khoảng ngày sai đến mức chưa đọc lịch được. */
    static List<FieldViolation> ofDates(LeaveRequest.Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        LocalDate from = content.fromDate();
        LocalDate to = content.toDate();
        if (content.leaveType() == LeaveType.HOLIDAY) {
            violations.add(new FieldViolation("leaveType", "Ngày lễ lấy từ lịch, không lập đơn nghỉ."));
        }
        if (to.isBefore(from)) {
            violations.add(new FieldViolation("toDate", "Ngày cuối không được trước ngày đầu."));
        } else if (ChronoUnit.DAYS.between(from, to) >= MAX_SPAN_DAYS) {
            violations.add(new FieldViolation("toDate", "Một đơn tối đa một năm."));
        } else if (content.leaveType() == LeaveType.ANNUAL && from.getYear() != to.getYear()) {
            violations.add(new FieldViolation("toDate", "Phép năm trừ theo từng năm: tách thành hai đơn."));
        }
        return violations;
    }

    /** Số ngày phải khớp số ngày làm việc của khoảng; chỉ ngày cuối được nghỉ một phần. */
    static List<FieldViolation> ofDays(LeaveRequest.Content content, WorkCalendar calendar) {
        BigDecimal workdays = BigDecimal.valueOf(
                calendar.workdays(content.fromDate(), content.toDate()).size());
        BigDecimal days = content.days();
        if (workdays.signum() == 0) {
            return List.of(new FieldViolation("fromDate", "Khoảng này không có ngày làm việc nào."));
        }
        if (days.compareTo(workdays) > 0
                || days.compareTo(workdays.subtract(BigDecimal.ONE)) <= 0
                || days.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
            return List.of(
                    new FieldViolation(
                            "days",
                            "Khoảng này có " + workdays.toPlainString()
                                    + " ngày làm việc; số ngày nghỉ phải bằng số đó, hoặc kém chưa tới một ngày khi ngày cuối nghỉ một phần."));
        }
        return List.of();
    }

    /** Số ngày nghỉ của từng ngày làm việc trong khoảng: mỗi ngày một công, ngày cuối nhận phần còn lại. */
    public static Map<LocalDate, BigDecimal> byDate(LeaveRequest.Content content, WorkCalendar calendar) {
        Map<LocalDate, BigDecimal> result = new LinkedHashMap<>();
        BigDecimal left = content.days();
        for (LocalDate date : calendar.workdays(content.fromDate(), content.toDate())) {
            BigDecimal part = left.min(BigDecimal.ONE);
            if (part.signum() > 0) {
                result.put(date, part);
                left = left.subtract(part);
            }
        }
        return result;
    }
}
