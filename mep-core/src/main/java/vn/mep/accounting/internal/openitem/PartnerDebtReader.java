package vn.mep.accounting.internal.openitem;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.openitem.PartnerDebtSummary.Amounts;
import vn.mep.accounting.internal.openitem.PartnerDebtSummary.Row;

/**
 * Gom công nợ mở theo đối tác. Mỗi đối tác một dòng nên tính cả bảng một lần rồi cắt trang trong bộ nhớ: tổng ở đầu bảng và thứ tự luôn
 * khớp với các dòng.
 */
@Component
class PartnerDebtReader {

    private static final String SQL = """
            select partner_id,
                coalesce(sum(open_amount) filter (where debt), 0) as total,
                coalesce(sum(open_amount) filter (where debt and days <= 0), 0) as not_due,
                coalesce(sum(open_amount) filter (where debt and days between 1 and 30), 0) as d30,
                coalesce(sum(open_amount) filter (where debt and days between 31 and 60), 0) as d60,
                coalesce(sum(open_amount) filter (where debt and days between 61 and 90), 0) as d90,
                coalesce(sum(open_amount) filter (where debt and days > 90), 0) as older,
                coalesce(sum(open_amount) filter (where debt and days is null), 0) as no_due,
                coalesce(sum(open_amount) filter (where not debt), 0) as prepaid
            from (select partner_id, open_amount, side = :debtSide as debt, :today - due_date as days
                from acc.open_item
                where partner_type = :type and system_code = :account and status = 'OPEN'
                    and (cast(:partner as uuid) is null or partner_id = :partner)) i
            group by partner_id
            """;

    private final JdbcClient jdbc;

    PartnerDebtReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    PartnerDebtSummary read(
            PartnerType type, LocalDate today, @Nullable UUID partnerId, boolean overdueOnly, Pageable pageable) {
        boolean customer = type == PartnerType.CUSTOMER;
        List<Row> rows = jdbc
                .sql(SQL)
                .param("type", type.name())
                .param("account", customer ? "131" : "331")
                .param("debtSide", (customer ? ItemSide.DEBIT : ItemSide.CREDIT).name())
                .param("today", today)
                .param("partner", partnerId)
                .query(PartnerDebtReader::row)
                .list()
                .stream()
                .filter(row -> !overdueOnly || row.amounts().overdue().signum() > 0)
                .sorted(order(pageable.getSort()))
                .toList();
        Amounts totals = rows.stream().map(Row::amounts).reduce(Amounts.ZERO, Amounts::plus);
        int from = (int) Math.min(pageable.getOffset(), rows.size());
        int to = Math.min(from + pageable.getPageSize(), rows.size());
        return new PartnerDebtSummary(today, totals, new PageImpl<>(rows.subList(from, to), pageable, rows.size()));
    }

    private static Row row(ResultSet rs, int n) throws SQLException {
        return new Row(
                rs.getObject("partner_id", UUID.class),
                new Amounts(
                        rs.getBigDecimal("total"),
                        rs.getBigDecimal("not_due"),
                        rs.getBigDecimal("d30"),
                        rs.getBigDecimal("d60"),
                        rs.getBigDecimal("d90"),
                        rs.getBigDecimal("older"),
                        rs.getBigDecimal("no_due"),
                        rs.getBigDecimal("prepaid")));
    }

    private static Comparator<Row> order(Sort sort) {
        Comparator<Row> order = Comparator.comparing(row -> 0);
        for (Sort.Order asked : sort) {
            Comparator<Row> next = switch (asked.getProperty()) {
                case "total" -> Comparator.comparing(row -> row.amounts().total());
                case "overdue" -> Comparator.comparing(row -> row.amounts().overdue());
                case "prepaid" -> Comparator.comparing(row -> row.amounts().prepaid());
                default -> Comparator.comparing(Row::partnerId);
            };
            order = order.thenComparing(asked.isDescending() ? next.reversed() : next);
        }
        return order;
    }
}
