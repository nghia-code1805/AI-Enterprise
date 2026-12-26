package vn.mep.reporting.internal.production;

import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.reporting.internal.support.ReportConditions;
import vn.mep.reporting.internal.support.ReportPeriod;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;

/** Giờ kế hoạch, giờ máy, giờ dừng và sản lượng theo trung tâm công việc. */
record EquipmentFigures(List<Center> rows, List<String> conditions) {

    record Criteria(ReportPeriod period, @Nullable UUID orgUnitId) {}

    /**
     * @param plannedHours     giờ kế hoạch của cả kỳ; trống khi chưa chốt đủ mọi ngày của kỳ (TK-83)
     * @param lostHours        giờ mất tính vào khả dụng, phần rơi vào kỳ
     * @param plannedStopHours giờ dừng có kế hoạch (bảo trì, không có việc), phần rơi vào kỳ
     * @param ongoing          số lần dừng chưa ghi giờ kết thúc
     */
    record Center(
            UUID workCenterId,
            String code,
            String name,
            BigDecimal standardHours,
            BigDecimal reportedHours,
            @Nullable BigDecimal plannedHours,
            BigDecimal lostHours,
            BigDecimal plannedStopHours,
            long ongoing,
            ScrapFigures.Output output) {}

    static EquipmentFigures read(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        String units = scope.filter("org_unit_id");
        long days = ChronoUnit.DAYS.between(
                        criteria.period().from(), criteria.period().to())
                + 1;
        List<Center> rows = ReportRows.bounded(DowntimeShares.bind(
                        scope.bind(jdbc.sql("""
                        select work_center_id, work_center_code, work_center_name, sum(standard) as standard, sum(reported) as reported,
                            sum(lost) as lost, sum(stopped) as stopped, sum(ongoing) as ongoing, sum(good) as good,
                            sum(rejected) as rejected, case when sum(closed) = :days then sum(planned) end as planned
                        from (
                            select work_center_id, work_center_code, work_center_name, standard_machine_hours as standard,
                                machine_hours as reported, 0 as lost, 0 as stopped, 0 as ongoing, good_quantity as good,
                                rejected_quantity as rejected, 0 as planned, 0 as closed
                            from bi.operation_output where entry_date between :from and :to %1$s
                            union all
                            select work_center_id, work_center_code, work_center_name, 0, 0,
                                case when planned then 0 else lost_in_period end, case when planned then lost_in_period else 0 end, 0, 0, 0, 0, 0
                            from (%2$s) d where work_center_id is not null %1$s
                            union all
                            select work_center_id, work_center_code, work_center_name, 0, 0, 0, 0, 1, 0, 0, 0, 0
                            from (%3$s) d where work_center_id is not null %1$s
                            union all
                            select work_center_id, work_center_code, work_center_name, 0, 0, 0, 0, 0, 0, 0, planned_hours, 1
                            from bi.capacity_day where work_date between :from and :to %1$s
                        ) f
                        group by work_center_id, work_center_code, work_center_name
                        having sum(reported) <> 0 or sum(good) <> 0 or sum(rejected) <> 0 or sum(lost) <> 0 or sum(stopped) <> 0
                            or sum(ongoing) <> 0 or sum(planned) <> 0
                        order by work_center_code, work_center_id limit %4$d
                        """.formatted(
                                        units, DowntimeShares.ENDED, DowntimeShares.ONGOING, ReportRows.FETCH_LIMIT))),
                        criteria.period())
                .param("from", criteria.period().from())
                .param("to", criteria.period().to())
                .param("days", days)
                .query((rs, n) -> new Center(
                        rs.getObject("work_center_id", UUID.class),
                        rs.getString("work_center_code"),
                        rs.getString("work_center_name"),
                        rs.getBigDecimal("standard"),
                        rs.getBigDecimal("reported"),
                        rs.getBigDecimal("planned"),
                        rs.getBigDecimal("lost"),
                        rs.getBigDecimal("stopped"),
                        rs.getLong("ongoing"),
                        new ScrapFigures.Output(rs.getBigDecimal("good"), rs.getBigDecimal("rejected"))))
                .list());
        List<String> conditions = new ArrayList<>(List.of(criteria.period().label()));
        ReportConditions.unit(jdbc, criteria.orgUnitId(), scope).ifPresent(conditions::add);
        return new EquipmentFigures(rows, List.copyOf(conditions));
    }

    long ongoing() {
        return rows.stream().mapToLong(Center::ongoing).sum();
    }
}
