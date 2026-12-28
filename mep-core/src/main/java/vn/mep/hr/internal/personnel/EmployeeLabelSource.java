package vn.mep.hr.internal.personnel;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelSource;

/** Mã và tên nhân viên; khác danh mục thường, chỉ người xem được danh sách nhân viên mới tra được (ADR 0072). */
@Component
class EmployeeLabelSource implements LabelSource {

    private final JdbcClient jdbc;

    EmployeeLabelSource(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String kind() {
        return "EMPLOYEE";
    }

    @Override
    public String requiredPermission() {
        return "hr.employee:read";
    }

    @Override
    public List<EntityLabel> labels(Collection<UUID> ids) {
        return jdbc.sql("select id, code, full_name, status from hr.employee where id in (:ids)")
                .param("ids", ids)
                .query((rs, row) -> new EntityLabel(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("full_name"),
                        !"ACTIVE".equals(rs.getString("status"))))
                .list();
    }
}
