package vn.mep.maintenance.internal;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.MachineAvailability;

/** Máy, phiếu bảo trì đang mở và lần dừng chưa kết thúc, cho việc xếp lịch xưởng (ADR 0065). Chỉ đọc. */
@Component
class SchedulingMachines implements MachineAvailability {

    private final JdbcClient jdbc;

    SchedulingMachines(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private record UpkeepRow(UUID equipmentId, Upkeep upkeep) {}

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Machine> machines(Set<UUID> workCenterIds) {
        if (workCenterIds.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<Upkeep>> upkeeps = jdbc
                .sql("""
                        select o.equipment_id, o.code, o.planned_on, o.estimated_hours
                        from mnt.maintenance_order o join mnt.equipment e on e.id = o.equipment_id
                        where o.status = 'OPEN' and e.work_center_id in (:centers) order by o.planned_on, o.code
                        """)
                .param("centers", workCenterIds)
                .query((rs, row) -> new UpkeepRow(
                        rs.getObject("equipment_id", UUID.class),
                        new Upkeep(
                                rs.getString("code"),
                                rs.getObject("planned_on", LocalDate.class),
                                rs.getBigDecimal("estimated_hours"))))
                .list()
                .stream()
                .collect(Collectors.groupingBy(
                        UpkeepRow::equipmentId, Collectors.mapping(UpkeepRow::upkeep, Collectors.toList())));
        return jdbc.sql("""
                        select e.id, e.code, e.work_center_id, d.started_at, d.expected_end_at
                        from mnt.equipment e left join mnt.downtime d
                            on d.equipment_id = e.id and d.ended_at is null and d.cancelled_at is null
                        where e.status = 'ACTIVE' and e.work_center_id in (:centers) order by e.code
                        """)
                .param("centers", workCenterIds)
                .query((rs, row) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new Machine(
                            id,
                            rs.getString("code"),
                            rs.getObject("work_center_id", UUID.class),
                            upkeeps.getOrDefault(id, List.of()),
                            stop(rs.getTimestamp("started_at"), rs.getTimestamp("expected_end_at")));
                })
                .list();
    }

    private static @Nullable Stop stop(@Nullable Timestamp startedAt, @Nullable Timestamp expectedEndAt) {
        return startedAt == null
                ? null
                : new Stop(startedAt.toInstant(), expectedEndAt == null ? null : expectedEndAt.toInstant());
    }
}
