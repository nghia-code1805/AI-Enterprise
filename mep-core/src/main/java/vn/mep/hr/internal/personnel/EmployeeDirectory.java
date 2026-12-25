package vn.mep.hr.internal.personnel;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.hr.internal.PayrollMonths;

/** Cài {@link HrApi} dưới RLS của tenant hiện tại: đọc nhân viên ở đây, phần bảng lương ủy quyền cho {@link PayrollMonths}. */
@Component
class EmployeeDirectory implements HrApi {

    private final JdbcClient jdbc;
    private final PayrollMonths months;

    EmployeeDirectory(JdbcClient jdbc, PayrollMonths months) {
        this.jdbc = jdbc;
        this.months = months;
    }

    @Transactional
    @Override
    public Optional<EmployeeInfo> employee(UUID employeeId) {
        return jdbc.sql("select id, code, full_name, org_unit_id, status from hr.employee where id = :id for share")
                .param("id", employeeId)
                .query((rs, n) -> new EmployeeInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("full_name"),
                        rs.getObject("org_unit_id", UUID.class),
                        EmployeeStatus.ACTIVE.name().equals(rs.getString("status"))))
                .optional();
    }

    @Transactional
    @Override
    public Optional<UUID> employeeIdByCode(String code) {
        return jdbc.sql("select id from hr.employee where lower(code) = lower(:code)")
                .param("code", code)
                .query(UUID.class)
                .optional();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public void requirePieceworkOpen(LocalDate date, Collection<UUID> employeeIds) {
        months.requireOpen(YearMonth.from(date), employeeIds);
    }

    @Transactional(readOnly = true)
    @Override
    public long unapprovedPayrolls(LocalDate from, LocalDate to) {
        return months.unapproved(from, to);
    }

    @Transactional(readOnly = true)
    @Override
    public List<UUID> unitsWithoutPayroll(YearMonth month) {
        return months.unitsWithoutPayroll(month);
    }
}
