package vn.mep.hr.internal.personnel;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;

/** Cài {@link HrApi}: đọc nhân viên cho module khác, dưới RLS của tenant hiện tại. */
@Component
class EmployeeDirectory implements HrApi {

    private final JdbcClient jdbc;

    EmployeeDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
}
