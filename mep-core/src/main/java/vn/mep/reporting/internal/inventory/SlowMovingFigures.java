package vn.mep.reporting.internal.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.reporting.internal.support.ReportConditions;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;

/** Mặt hàng còn tồn mà không có lần xuất nào sau ngày mốc. Chuyển kho không phải là xuất; phiếu xuất đã đảo không tính. */
public record SlowMovingFigures(List<Item> rows, BigDecimal totalValue, List<String> conditions) {

    /** @param idleSince ngày mốc: lần xuất cuối bằng hoặc trước ngày này là chậm */
    record Criteria(int days, LocalDate idleSince, @Nullable UUID orgUnitId) {}

    record Item(
            UUID itemId,
            String code,
            String name,
            String uomCode,
            BigDecimal quantity,
            BigDecimal value,
            @Nullable LocalDate lastIssuedOn,
            @Nullable LocalDate lastReceivedOn) {}

    private static final String IDLE_ITEMS = """
            from (select tenant_id, item_id, sum(quantity) as quantity, sum(value) as value
                    from bi.stock_on_hand where quantity > 0 %1$s group by tenant_id, item_id) s
                join bi.item i on i.tenant_id = s.tenant_id and i.id = s.item_id
                left join (select tenant_id, item_id, max(issued_on) as issued_on, max(received_on) as received_on
                    from bi.stock_flow where true %1$s group by tenant_id, item_id) f
                    on f.tenant_id = s.tenant_id and f.item_id = s.item_id
            where f.issued_on is null or f.issued_on <= :idleSince
            """;

    /** Số mặt hàng chậm luân chuyển, cho trang tổng quan. */
    public static long count(JdbcClient jdbc, LocalDate idleSince, ReportScope scope) {
        return scope.bind(jdbc.sql("select count(*) " + IDLE_ITEMS.formatted(scope.filter("org_unit_id"))))
                .param("idleSince", idleSince)
                .query(Long.class)
                .single();
    }

    static SlowMovingFigures read(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        // Thứ tự theo ngày xuất, không theo giá trị: người không được xem giá vốn không suy được mặt hàng nào đắt hơn.
        List<Item> rows = ReportRows.bounded(scope.bind(jdbc.sql(
                        "select i.id, i.code, i.name, i.uom_code, s.quantity, s.value, f.issued_on, f.received_on "
                                + IDLE_ITEMS.formatted(scope.filter("org_unit_id"))
                                + " order by f.issued_on nulls first, i.code, i.id limit " + ReportRows.FETCH_LIMIT))
                .param("idleSince", criteria.idleSince())
                .query((rs, n) -> new Item(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("uom_code"),
                        rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("value"),
                        rs.getObject("issued_on", LocalDate.class),
                        rs.getObject("received_on", LocalDate.class)))
                .list());
        List<String> conditions =
                new ArrayList<>(List.of("Không có lần xuất nào trong " + criteria.days() + " ngày gần nhất"));
        ReportConditions.unit(jdbc, criteria.orgUnitId(), scope).ifPresent(conditions::add);
        return new SlowMovingFigures(
                rows, rows.stream().map(Item::value).reduce(BigDecimal.ZERO, BigDecimal::add), List.copyOf(conditions));
    }
}
