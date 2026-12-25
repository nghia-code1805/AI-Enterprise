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

/** Chi phí nhân công và số nhập kho theo mặt hàng, từ chứng từ giá thành đã ghi sổ. */
record LaborCostFigures(List<Item> rows, BigDecimal totalCost, List<String> conditions) {

    /** @param period các tháng tròn */
    record Criteria(ReportPeriod period, @Nullable UUID orgUnitId) {}

    record Item(UUID itemId, String code, String name, String uomCode, BigDecimal cost, BigDecimal received) {}

    static LaborCostFigures read(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        List<Item> rows = ReportRows.bounded(
                scope.bind(jdbc.sql("""
                        select i.id, i.code, i.name, i.uom_code, c.cost, c.received
                        from (select tenant_id, item_id, sum(labor_cost) as cost, sum(received_quantity) as received
                                from bi.labor_cost where entry_date between :from and :to %s group by tenant_id, item_id) c
                            join bi.item i on i.tenant_id = c.tenant_id and i.id = c.item_id
                        where c.cost <> 0 or c.received <> 0
                        order by i.code, i.id limit %d
                        """.formatted(scope.filter("org_unit_id"), ReportRows.FETCH_LIMIT)))
                        .param("from", criteria.period().from())
                        .param("to", criteria.period().to())
                        .query((rs, n) -> new Item(
                                rs.getObject("id", UUID.class),
                                rs.getString("code"),
                                rs.getString("name"),
                                rs.getString("uom_code"),
                                rs.getBigDecimal("cost"),
                                rs.getBigDecimal("received")))
                        .list());
        List<String> conditions = new ArrayList<>(List.of(criteria.period().label()));
        ReportConditions.unit(jdbc, criteria.orgUnitId(), scope).ifPresent(conditions::add);
        return new LaborCostFigures(
                rows, rows.stream().map(Item::cost).reduce(BigDecimal.ZERO, BigDecimal::add), List.copyOf(conditions));
    }
}
