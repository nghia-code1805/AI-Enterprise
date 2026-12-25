package vn.mep.reporting.internal.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.reporting.internal.support.ReportPeriod;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;

/**
 * Số thô của báo cáo doanh thu, đọc từ {@code bi.sales_line}; chưa làm tròn và chưa ẩn giá vốn.
 *
 * @param rows       các nhóm theo thứ tự hiển thị
 * @param total      tổng của mọi nhóm
 * @param conditions điều kiện lọc bằng lời, cho tệp xuất
 */
record SalesFigures(List<Group> rows, Sums total, List<String> conditions) {

    private static final Sums NOTHING = new Sums(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

    /** Điều kiện của người dùng; {@code scope} đi riêng vì suy từ quyền. */
    record Criteria(
            ReportPeriod period,
            SalesGrouping groupBy,
            @Nullable UUID orgUnitId,
            @Nullable UUID customerId,
            @Nullable UUID itemId) {}

    record Sums(BigDecimal quantity, BigDecimal revenue, BigDecimal reduction, BigDecimal cost) {

        Sums plus(Sums other) {
            return new Sums(
                    quantity.add(other.quantity),
                    revenue.add(other.revenue),
                    reduction.add(other.reduction),
                    cost.add(other.cost));
        }
    }

    /** Một nhóm; {@code key} trống là phần không chia được cho nhóm nào. */
    record Group(
            @Nullable String key,
            @Nullable String code,
            @Nullable String name,
            @Nullable String uom,
            Sums sums) {}

    static SalesFigures read(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        SalesGrouping grouping = criteria.groupBy();
        List<Group> rows = ReportRows.bounded(filtered(
                        jdbc.sql("""
                        with lines as (
                            select %s, s.quantity, s.revenue, s.reduction, s.cost
                            from bi.sales_line s %s
                            where s.entry_date between :from and :to %s)
                        select key, code, name, uom, sum(quantity) as quantity, sum(revenue) as revenue, sum(reduction) as reduction,
                            sum(cost) as cost
                        from lines group by key, code, name, uom order by %s limit %d
                        """.formatted(
                                        grouping.columns(),
                                        grouping.join(),
                                        conditions(criteria, scope),
                                        grouping.order(),
                                        ReportRows.FETCH_LIMIT)),
                        criteria,
                        scope)
                .query((rs, n) -> new Group(
                        rs.getString("key"),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("uom"),
                        new Sums(
                                rs.getBigDecimal("quantity"),
                                rs.getBigDecimal("revenue"),
                                rs.getBigDecimal("reduction"),
                                rs.getBigDecimal("cost"))))
                .list());
        Sums total = rows.stream().map(Group::sums).reduce(NOTHING, Sums::plus);
        return new SalesFigures(rows, total, described(jdbc, criteria, scope));
    }

    private static String conditions(Criteria criteria, ReportScope scope) {
        return (scope.wholeTenant() ? "" : " and s.org_unit_id in (:units)")
                + (criteria.customerId() == null ? "" : " and s.customer_id = :customer")
                + (criteria.itemId() == null ? "" : " and s.item_id = :item");
    }

    private static JdbcClient.StatementSpec filtered(
            JdbcClient.StatementSpec statement, Criteria criteria, ReportScope scope) {
        LocalDate from = criteria.period().from();
        LocalDate to = criteria.period().to();
        JdbcClient.StatementSpec bound = statement.param("from", from).param("to", to);
        if (scope.orgUnitIds() != null) {
            bound = bound.param("units", scope.orgUnitIds());
        }
        if (criteria.customerId() != null) {
            bound = bound.param("customer", criteria.customerId());
        }
        return criteria.itemId() == null ? bound : bound.param("item", criteria.itemId());
    }

    private static List<String> described(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        List<String> lines = new ArrayList<>();
        lines.add(criteria.period().label());
        lines.add("Nhóm theo: " + criteria.groupBy().label());
        named(jdbc, "org_unit", criteria.orgUnitId()).ifPresent(name -> lines.add("Đơn vị: " + name));
        if (criteria.orgUnitId() == null && !scope.wholeTenant()) {
            lines.add("Đơn vị: các đơn vị người xuất được xem");
        }
        named(jdbc, "customer", criteria.customerId()).ifPresent(name -> lines.add("Khách hàng: " + name));
        named(jdbc, "item", criteria.itemId()).ifPresent(name -> lines.add("Mặt hàng: " + name));
        return List.copyOf(lines);
    }

    private static Optional<String> named(JdbcClient jdbc, String view, @Nullable UUID id) {
        return id == null
                ? Optional.empty()
                : jdbc.sql("select code || ' – ' || name from bi." + view + " where id = :id")
                        .param("id", id)
                        .query(String.class)
                        .optional();
    }
}
