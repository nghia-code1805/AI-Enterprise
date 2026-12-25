package vn.mep.hr.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Ngày công đang có hiệu lực: dòng của bảng công đã ghi sổ và chưa bị đảo. Không kiểm quyền. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class PostedTimesheets {

    private final JdbcClient jdbc;

    PostedTimesheets(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Một người trong một ngày. */
    public record PostedDay(
            UUID employeeId,
            LocalDate workDate,
            String docNo,
            @Nullable String leaveType,
            BigDecimal leaveDays,
            BigDecimal overtimeHours) {}

    /**
     * Một người trong một ngày, đủ số giờ cho bảng lương.
     *
     * @param dayType   tên của {@code DayType}
     * @param leaveType tên của {@code LeaveType}
     */
    public record WorkedDay(
            UUID employeeId,
            LocalDate workDate,
            String dayType,
            BigDecimal workHours,
            BigDecimal nightHours,
            BigDecimal overtimeDayHours,
            BigDecimal overtimeNightHours,
            @Nullable String leaveType,
            BigDecimal leaveDays) {}

    /** Như {@link #days} với đủ số giờ của từng ngày. */
    public List<WorkedDay> workedDays(Collection<UUID> employeeIds, LocalDate from, LocalDate to) {
        return query(
                "l.day_type, l.work_hours, l.night_hours, l.overtime_day_hours, l.overtime_night_hours",
                employeeIds,
                from,
                to,
                (rs, n) -> new WorkedDay(
                        rs.getObject("employee_id", UUID.class),
                        rs.getObject("work_date", LocalDate.class),
                        rs.getString("day_type"),
                        rs.getBigDecimal("work_hours"),
                        rs.getBigDecimal("night_hours"),
                        rs.getBigDecimal("overtime_day_hours"),
                        rs.getBigDecimal("overtime_night_hours"),
                        rs.getString("leave_type"),
                        rs.getBigDecimal("leave_days")));
    }

    /** Ngày công của các nhân viên trong {@code [from, to]}. */
    public List<PostedDay> days(Collection<UUID> employeeIds, LocalDate from, LocalDate to) {
        return query(
                "t.doc_no, l.overtime_day_hours + l.overtime_night_hours as overtime_hours",
                employeeIds,
                from,
                to,
                (rs, n) -> new PostedDay(
                        rs.getObject("employee_id", UUID.class),
                        rs.getObject("work_date", LocalDate.class),
                        rs.getString("doc_no"),
                        rs.getString("leave_type"),
                        rs.getBigDecimal("leave_days"),
                        rs.getBigDecimal("overtime_hours")));
    }

    /** Giờ làm thêm từ đầu {@code year} tới lúc bắt đầu dùng MEP, theo mẫu nhập {@code TAX_OPENING}; người không có thì vắng mặt. */
    public Map<UUID, BigDecimal> openingOvertime(Collection<UUID> employeeIds, int year) {
        if (employeeIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, BigDecimal> hours = new HashMap<>();
        jdbc.sql(
                        "select employee_id, overtime_hours from hr.tax_opening where tax_year = :year and employee_id in (:ids)")
                .param("year", year)
                .param("ids", Set.copyOf(employeeIds))
                .query(rs -> {
                    hours.put(rs.getObject("employee_id", UUID.class), rs.getBigDecimal("overtime_hours"));
                });
        return hours;
    }

    private <T> List<T> query(
            String columns, Collection<UUID> employeeIds, LocalDate from, LocalDate to, RowMapper<T> row) {
        if (employeeIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select l.employee_id, l.work_date, l.leave_type, l.leave_days, " + columns + """
                         from hr.timesheet_line l
                        join hr.timesheet t on t.tenant_id = l.tenant_id and t.id = l.timesheet_id
                        where l.employee_id in (:employees) and l.work_date between :from and :to
                          and t.status = 'POSTED' and t.reversal_of_id is null
                          and not exists (select 1 from hr.timesheet r
                                          where r.tenant_id = t.tenant_id and r.reversal_of_id = t.id and r.status = 'POSTED')
                        order by l.employee_id, l.work_date
                        """)
                .param("employees", Set.copyOf(employeeIds))
                .param("from", from)
                .param("to", to)
                .query(row)
                .list();
    }
}
