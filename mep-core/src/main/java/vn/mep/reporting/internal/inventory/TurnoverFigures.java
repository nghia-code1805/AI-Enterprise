package vn.mep.reporting.internal.inventory;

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

/** Số thô của vòng quay tồn kho; chưa làm tròn và chưa ẩn giá trị. */
record TurnoverFigures(List<Group> rows, Sums total, List<String> conditions) {

    /** @param period các tháng tròn */
    record Criteria(
            ReportPeriod period,
            TurnoverGrouping groupBy,
            @Nullable UUID orgUnitId) {}

    /**
     * @param opening    giá trị tồn đầu kỳ
     * @param closing    giá trị tồn cuối kỳ
     * @param checkpoints tổng giá trị tồn ở đầu kỳ và cuối từng tháng (số tháng cộng một mốc)
     * @param issued     giá trị xuất trong kỳ
     */
    record Sums(BigDecimal opening, BigDecimal closing, BigDecimal checkpoints, BigDecimal issued) {

        private static final Sums NOTHING =
                new Sums(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        Sums plus(Sums other) {
            return new Sums(
                    opening.add(other.opening),
                    closing.add(other.closing),
                    checkpoints.add(other.checkpoints),
                    issued.add(other.issued));
        }
    }

    record Group(
            @Nullable String key,
            @Nullable String code,
            @Nullable String name,
            Sums sums) {}

    /**
     * Tồn ở một mốc = tồn hiện tại trừ mọi biến động sau mốc đó. Một biến động ở tháng thứ k (từ 0) nằm sau k + 1 mốc, sau kỳ thì nằm sau
     * tất cả, nên tổng các mốc tính được trong một lượt quét.
     */
    static TurnoverFigures read(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        ReportPeriod period = criteria.period();
        TurnoverGrouping grouping = criteria.groupBy();
        List<Group> rows = ReportRows.bounded(scope.bind(jdbc.sql("""
                        with t as (
                            select tenant_id, item_id, warehouse_id, value as current, 0::numeric as later, 0::numeric as after_end,
                                0::numeric as weighted, 0::numeric as issued
                            from bi.stock_on_hand where true %1$s
                            union all
                            select tenant_id, item_id, warehouse_id, 0, value, case when entry_date > :to then value else 0 end,
                                value * least(:checkpoints, 12 * (extract(year from entry_date) - extract(year from cast(:from as date)))
                                    + extract(month from entry_date) - extract(month from cast(:from as date)) + 1),
                                case when entry_date <= :to then issued_value else 0 end
                            from bi.stock_flow where entry_date >= :from %1$s),
                        named as (select %2$s, t.current, t.later, t.after_end, t.weighted, t.issued from t %3$s)
                        select key, code, name, sum(current) - sum(later) as opening, sum(current) - sum(after_end) as closing,
                            :checkpoints * sum(current) - sum(weighted) as checkpoints, sum(issued) as issued
                        from named group by key, code, name
                        having sum(issued) <> 0 or :checkpoints * sum(current) - sum(weighted) <> 0
                        order by (key is null), code, key limit %4$d
                        """.formatted(
                        scope.filter("org_unit_id"), grouping.columns(), grouping.join(), ReportRows.FETCH_LIMIT)))
                .param("from", period.from())
                .param("to", period.to())
                .param("checkpoints", period.months() + 1)
                .query((rs, n) -> new Group(
                        rs.getString("key"),
                        rs.getString("code"),
                        rs.getString("name"),
                        new Sums(
                                rs.getBigDecimal("opening"),
                                rs.getBigDecimal("closing"),
                                rs.getBigDecimal("checkpoints"),
                                rs.getBigDecimal("issued"))))
                .list());
        List<String> conditions = new ArrayList<>(List.of(period.label(), "Nhóm theo: " + grouping.label()));
        ReportConditions.unit(jdbc, criteria.orgUnitId(), scope).ifPresent(conditions::add);
        return new TurnoverFigures(
                rows, rows.stream().map(Group::sums).reduce(Sums.NOTHING, Sums::plus), List.copyOf(conditions));
    }
}
