package vn.mep.hr.internal;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Nhân viên như chấm công và nghỉ phép cần biết: đơn vị và khoảng ngày làm việc. Không kiểm quyền. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class StaffDirectory {

    private static final String SELECT =
            "select id, code, org_unit_id, status, hire_date, leave_date from hr.employee ";

    private static final RowMapper<Staff> ROW = (rs, n) -> new Staff(
            rs.getObject("id", UUID.class),
            rs.getString("code"),
            rs.getObject("org_unit_id", UUID.class),
            "ACTIVE".equals(rs.getString("status")),
            rs.getObject("hire_date", LocalDate.class),
            rs.getObject("leave_date", LocalDate.class));

    private final JdbcClient jdbc;

    StaffDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Một nhân viên. */
    public record Staff(
            UUID id,
            String code,
            UUID orgUnitId,
            boolean active,
            @Nullable LocalDate hireDate,
            @Nullable LocalDate leaveDate) {

        /** Đang thuộc doanh nghiệp ở {@code date}; người đã nghỉ mà không ghi ngày nghỉ thì không ngày nào. */
        public boolean employedOn(LocalDate date) {
            boolean notLeft = leaveDate == null ? active : !date.isAfter(leaveDate);
            return notLeft && (hireDate == null || !date.isBefore(hireDate));
        }
    }

    public Map<UUID, Staff> of(Collection<UUID> ids) {
        return byId(ids, "");
    }

    /** Như {@link #of} và khóa các dòng theo thứ tự id tới hết transaction: đơn nghỉ và bảng công của một người xếp hàng ở đây. */
    public Map<UUID, Staff> lock(Collection<UUID> ids) {
        return byId(ids, " for update");
    }

    /** Khóa một người; rỗng khi không có. */
    public Optional<Staff> lock(UUID id) {
        return Optional.ofNullable(lock(List.of(id)).get(id));
    }

    /** Nhân viên của các đơn vị có ít nhất một ngày làm việc trong khoảng, theo mã. */
    public List<Staff> inUnits(Set<UUID> orgUnitIds, LocalDate from, LocalDate to) {
        if (orgUnitIds.isEmpty()) {
            return List.of();
        }
        return jdbc
                .sql(SELECT + "where org_unit_id in (:units) order by lower(code)")
                .param("units", orgUnitIds)
                .query(ROW)
                .list()
                .stream()
                .filter(staff -> from.datesUntil(to.plusDays(1)).anyMatch(staff::employedOn))
                .toList();
    }

    private Map<UUID, Staff> byId(Collection<UUID> ids, String lock) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc
                .sql(SELECT + "where id in (:ids) order by id" + lock)
                .param("ids", Set.copyOf(ids))
                .query(ROW)
                .list()
                .stream()
                .collect(Collectors.toMap(Staff::id, staff -> staff));
    }
}
