package vn.mep.hr.internal.timeclock;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.calendar.ShiftTimes;
import vn.mep.hr.internal.calendar.WorkCalendars;
import vn.mep.hr.internal.calendar.WorkCalendars.ShiftHours;

/** Dựng {@link ShiftPlan} từ dữ liệu của tenant hiện tại. Không kiểm quyền. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class ShiftPlans {

    private final ShiftAssignmentRepository assignments;
    private final WorkCalendars calendars;

    ShiftPlans(ShiftAssignmentRepository assignments, WorkCalendars calendars) {
        this.assignments = assignments;
        this.calendars = calendars;
    }

    /** Phân ca của các nhân viên, đủ để xét mọi ngày công trong {@code [from, to]}. */
    ShiftPlan of(Collection<UUID> employeeIds, LocalDate from, LocalDate to) {
        Map<UUID, ShiftTimes> shifts = calendars.shiftTimes();
        List<ShiftAssignment> rows = employeeIds.isEmpty()
                ? List.of()
                : assignments.ofEmployees(employeeIds, from.minusDays(1), to.plusDays(1));
        return new ShiftPlan(
                rows,
                shifts,
                calendars.defaultShift().map(ShiftHours::id).map(shifts::get).orElse(null));
    }
}
