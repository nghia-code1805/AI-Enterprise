package vn.mep.reporting.internal.production;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.reporting.internal.support.ReportConditions;
import vn.mep.reporting.internal.support.ReportPeriod;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;

/** Giờ máy và sản lượng theo trung tâm công việc. */
record EquipmentFigures(List<Center> rows, List<String> conditions) {

    record Criteria(ReportPeriod period, @Nullable UUID orgUnitId) {}

    record Center(
            UUID workCenterId,
            String code,
            String name,
            BigDecimal standardHours,
            BigDecimal reportedHours,
            ScrapFigures.Output output) {}

    static EquipmentFigures read(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        List<Center> rows = ReportRows.bounded(scope.bind(
                        jdbc.sql("""
                        select work_center_id, work_center_code, work_center_name, sum(standard_machine_hours) as standard,
                            sum(machine_hours) as reported, sum(good_quantity) as good, sum(rejected_quantity) as rejected
                        from bi.operation_output where entry_date between :from and :to %s
                        group by work_center_id, work_center_code, work_center_name
                        having sum(machine_hours) <> 0 or sum(good_quantity) <> 0 or sum(rejected_quantity) <> 0
                        order by work_center_code, work_center_id limit %d
                        """.formatted(scope.filter("org_unit_id"), ReportRows.FETCH_LIMIT)))
                .param("from", criteria.period().from())
                .param("to", criteria.period().to())
                .query((rs, n) -> new Center(
                        rs.getObject("work_center_id", UUID.class),
                        rs.getString("work_center_code"),
                        rs.getString("work_center_name"),
                        rs.getBigDecimal("standard"),
                        rs.getBigDecimal("reported"),
                        new ScrapFigures.Output(rs.getBigDecimal("good"), rs.getBigDecimal("rejected"))))
                .list());
        List<String> conditions = new ArrayList<>(List.of(criteria.period().label()));
        ReportConditions.unit(jdbc, criteria.orgUnitId(), scope).ifPresent(conditions::add);
        return new EquipmentFigures(rows, List.copyOf(conditions));
    }
}
