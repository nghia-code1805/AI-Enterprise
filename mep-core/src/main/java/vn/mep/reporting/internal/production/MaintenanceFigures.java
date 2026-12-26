package vn.mep.reporting.internal.production;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.reporting.internal.support.ReportConditions;
import vn.mep.reporting.internal.support.ReportPeriod;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;

/** Giờ dừng, phiếu bảo trì tới hạn và chi phí theo thiết bị; đơn vị là đơn vị hiện tại của thiết bị. */
record MaintenanceFigures(List<Machine> rows, Numbers total, List<String> conditions) {

    /** @param today phiếu còn mở có hạn trước ngày này là quá hạn */
    record Criteria(
            ReportPeriod period, LocalDate today, @Nullable UUID orgUnitId) {}

    record Machine(UUID equipmentId, String code, String name, Numbers numbers) {}

    /**
     * @param breakdowns     số lần hỏng bắt đầu trong kỳ và đã kết thúc
     * @param breakdownHours giờ mất trọn vẹn của các lần hỏng đó, kể cả phần rơi ngoài kỳ, để số trung bình không phụ thuộc chỗ cắt kỳ
     * @param lostHours      giờ mất tính vào khả dụng, phần rơi vào kỳ
     */
    record Numbers(
            long breakdowns,
            BigDecimal breakdownHours,
            BigDecimal lostHours,
            BigDecimal maintenanceHours,
            long ongoing,
            long onTime,
            long late,
            BigDecimal parts,
            BigDecimal services) {

        static final Numbers ZERO = new Numbers(
                0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO);

        static Numbers of(ResultSet rs) throws SQLException {
            return new Numbers(
                    rs.getLong("breakdowns"),
                    rs.getBigDecimal("breakdown_hours"),
                    rs.getBigDecimal("lost"),
                    rs.getBigDecimal("maintenance"),
                    rs.getLong("ongoing"),
                    rs.getLong("on_time"),
                    rs.getLong("late"),
                    rs.getBigDecimal("parts"),
                    rs.getBigDecimal("services"));
        }

        Numbers plus(Numbers other) {
            return new Numbers(
                    breakdowns + other.breakdowns,
                    breakdownHours.add(other.breakdownHours),
                    lostHours.add(other.lostHours),
                    maintenanceHours.add(other.maintenanceHours),
                    ongoing + other.ongoing,
                    onTime + other.onTime,
                    late + other.late,
                    parts.add(other.parts),
                    services.add(other.services));
        }
    }

    static MaintenanceFigures read(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        List<Machine> rows = ReportRows.bounded(DowntimeShares.bind(
                        scope.bind(jdbc.sql("""
                        select e.id, e.code, e.name, sum(f.breakdowns) as breakdowns, sum(f.breakdown_hours) as breakdown_hours,
                            sum(f.lost) as lost, sum(f.maintenance) as maintenance, sum(f.ongoing) as ongoing, sum(f.on_time) as on_time,
                            sum(f.late) as late, sum(f.parts) as parts, sum(f.services) as services
                        from (
                            select equipment_id,
                                case when reason = 'BREAKDOWN' and started_at >= :periodStart then 1 else 0 end as breakdowns,
                                case when reason = 'BREAKDOWN' and started_at >= :periodStart then lost_hours else 0 end as breakdown_hours,
                                case when planned then 0 else lost_in_period end as lost,
                                case when reason = 'MAINTENANCE' then lost_in_period else 0 end as maintenance,
                                0 as ongoing, 0 as on_time, 0 as late, 0 as parts, 0 as services
                            from (%1$s) d
                            union all
                            select equipment_id, 0, 0, 0, 0, 1, 0, 0, 0, 0 from (%2$s) d
                            union all
                            select equipment_id, 0, 0, 0, 0, 0,
                                case when done_on <= due_on then 1 else 0 end,
                                case when coalesce(done_on, :today) > due_on then 1 else 0 end, 0, 0
                            from bi.maintenance_order where due_on between :from and :to
                            union all
                            select equipment_id, 0, 0, 0, 0, 0, 0, 0,
                                case when kind = 'PART' then amount else 0 end, case when kind = 'SERVICE' then amount else 0 end
                            from bi.maintenance_cost where entry_date between :from and :to
                        ) f join bi.equipment e on e.id = f.equipment_id
                        where true %3$s
                        group by e.id, e.code, e.name order by e.code, e.id limit %4$d
                        """.formatted(
                                        DowntimeShares.ENDED,
                                        DowntimeShares.ONGOING,
                                        scope.filter("e.org_unit_id"),
                                        ReportRows.FETCH_LIMIT))),
                        criteria.period())
                .param("today", criteria.today())
                .param("from", criteria.period().from())
                .param("to", criteria.period().to())
                .query((rs, n) -> new Machine(
                        rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), Numbers.of(rs)))
                .list());
        List<String> conditions = new ArrayList<>(List.of(criteria.period().label()));
        ReportConditions.unit(jdbc, criteria.orgUnitId(), scope).ifPresent(conditions::add);
        return new MaintenanceFigures(
                rows, rows.stream().map(Machine::numbers).reduce(Numbers.ZERO, Numbers::plus), List.copyOf(conditions));
    }
}
