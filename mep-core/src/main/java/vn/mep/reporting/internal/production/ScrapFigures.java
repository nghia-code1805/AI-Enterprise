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

/** Số đạt, số hỏng theo phiếu báo công đoạn đã ghi sổ. */
record ScrapFigures(List<Group> rows, Output total, List<String> conditions) {

    record Criteria(
            ReportPeriod period,
            ScrapGrouping groupBy,
            @Nullable UUID orgUnitId) {}

    record Output(BigDecimal good, BigDecimal rejected) {

        static final Output NOTHING = new Output(BigDecimal.ZERO, BigDecimal.ZERO);

        Output plus(Output other) {
            return new Output(good.add(other.good), rejected.add(other.rejected));
        }
    }

    record Group(
            String key, @Nullable String code, @Nullable String name, Output output) {}

    static ScrapFigures read(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        ScrapGrouping grouping = criteria.groupBy();
        List<Group> rows = ReportRows.bounded(scope.bind(jdbc.sql("""
                        select key, code, name, sum(good_quantity) as good, sum(rejected_quantity) as rejected
                        from (select %s, o.good_quantity, o.rejected_quantity
                            from bi.operation_output o %s where o.entry_date between :from and :to %s) lines
                        group by key, code, op_no, name
                        having sum(good_quantity) <> 0 or sum(rejected_quantity) <> 0
                        order by code, op_no, key limit %d
                        """.formatted(
                        grouping.columns(), grouping.join(), scope.filter("o.org_unit_id"), ReportRows.FETCH_LIMIT)))
                .param("from", criteria.period().from())
                .param("to", criteria.period().to())
                .query((rs, n) -> new Group(
                        rs.getString("key"),
                        rs.getString("code"),
                        rs.getString("name"),
                        new Output(rs.getBigDecimal("good"), rs.getBigDecimal("rejected"))))
                .list());
        List<String> conditions = new ArrayList<>(List.of(criteria.period().label(), "Nhóm theo: " + grouping.label()));
        ReportConditions.unit(jdbc, criteria.orgUnitId(), scope).ifPresent(conditions::add);
        return new ScrapFigures(
                rows, rows.stream().map(Group::output).reduce(Output.NOTHING, Output::plus), List.copyOf(conditions));
    }
}
