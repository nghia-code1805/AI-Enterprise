package vn.mep.reporting.internal.cash;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.reporting.internal.support.ReportConditions;
import vn.mep.reporting.internal.support.ReportPeriod;
import vn.mep.reporting.internal.support.ReportRows;
import vn.mep.reporting.internal.support.ReportScope;

/** Số thô của dòng tiền; chưa làm tròn. */
record CashFlowFigures(List<Group> rows, Flow total, List<String> conditions) {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MM/yyyy");
    private static final DateTimeFormatter MONTH_KEY = DateTimeFormatter.ofPattern("yyyy-MM");

    private static final String FLOWS = """
            coalesce(sum(debit - internal_in) filter (where entry_date >= :from), 0) as receipts,
            coalesce(sum(credit - internal_out) filter (where entry_date >= :from), 0) as payments,
            coalesce(sum(internal_in) filter (where entry_date >= :from), 0) as internal_in,
            coalesce(sum(internal_out) filter (where entry_date >= :from), 0) as internal_out,
            coalesce(sum(debit - credit) filter (where entry_date < :from), 0) as opening""";

    record Criteria(
            ReportPeriod period,
            CashFlowGrouping groupBy,
            @Nullable UUID orgUnitId) {}

    /** Luôn có: đầu kỳ + thu + chuyển vào − chi − chuyển ra = cuối kỳ. */
    record Flow(
            BigDecimal opening,
            BigDecimal receipts,
            BigDecimal payments,
            BigDecimal internalIn,
            BigDecimal internalOut) {

        static final Flow NOTHING =
                new Flow(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        BigDecimal closing() {
            return opening.add(receipts).add(internalIn).subtract(payments).subtract(internalOut);
        }

        Flow openingAt(BigDecimal balance) {
            return new Flow(balance, receipts, payments, internalIn, internalOut);
        }

        Flow plus(Flow other) {
            return new Flow(
                    opening.add(other.opening),
                    receipts.add(other.receipts),
                    payments.add(other.payments),
                    internalIn.add(other.internalIn),
                    internalOut.add(other.internalOut));
        }
    }

    record Group(@Nullable String key, String code, String name, Flow flow) {}

    static CashFlowFigures read(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        boolean byAccount = criteria.groupBy() == CashFlowGrouping.CASH_ACCOUNT;
        BigDecimal opening = balanceBefore(jdbc, criteria.period().from(), scope);
        List<Group> rows = byAccount ? byAccount(jdbc, criteria, scope) : byTime(jdbc, criteria, scope, opening);
        // Theo thời gian, đầu kỳ của dòng sau là cuối kỳ của dòng trước: không cộng các đầu kỳ.
        Flow total =
                rows.stream().map(Group::flow).reduce(Flow.NOTHING, Flow::plus).openingAt(opening);
        List<String> conditions = new ArrayList<>(List.of(
                criteria.period().label(), "Nhóm theo: " + criteria.groupBy().label()));
        ReportConditions.unit(jdbc, criteria.orgUnitId(), scope).ifPresent(conditions::add);
        return new CashFlowFigures(rows, total, List.copyOf(conditions));
    }

    private static List<Group> byAccount(JdbcClient jdbc, Criteria criteria, ReportScope scope) {
        return ReportRows.bounded(scope.bind(
                        jdbc.sql("""
                        select f.cash_account_id::text as key, coalesce(a.code, f.account_code) as code, a.name, f.receipts, f.payments,
                            f.internal_in, f.internal_out, f.opening
                        from (select tenant_id, cash_account_id, case when cash_account_id is null then account_code end as account_code, %s
                                from bi.cash_line where entry_date <= :to %s group by 1, 2, 3) f
                            left join bi.cash_account a on a.tenant_id = f.tenant_id and a.id = f.cash_account_id
                        where f.receipts <> 0 or f.payments <> 0 or f.internal_in <> 0 or f.internal_out <> 0 or f.opening <> 0
                        order by (f.cash_account_id is null), 2, 1 limit %d
                        """.formatted(FLOWS, scope.filter("org_unit_id"), ReportRows.FETCH_LIMIT)))
                .param("from", criteria.period().from())
                .param("to", criteria.period().to())
                .query((rs, n) -> new Group(
                        rs.getString("key"),
                        rs.getString("code"),
                        ReportRows.nameOf(rs.getString("key"), rs.getString("name")),
                        new Flow(
                                rs.getBigDecimal("opening"),
                                rs.getBigDecimal("receipts"),
                                rs.getBigDecimal("payments"),
                                rs.getBigDecimal("internal_in"),
                                rs.getBigDecimal("internal_out"))))
                .list());
    }

    /** Một dòng cho mỗi ngày hoặc tháng có phát sinh; đầu kỳ của dòng sau là cuối kỳ của dòng trước. */
    private static List<Group> byTime(JdbcClient jdbc, Criteria criteria, ReportScope scope, BigDecimal opening) {
        boolean monthly = criteria.groupBy() == CashFlowGrouping.MONTH;
        record Moved(LocalDate start, Flow flow) {}
        List<Moved> moved = ReportRows.bounded(scope.bind(jdbc.sql("""
                        select %s as start, sum(debit - internal_in) as receipts, sum(credit - internal_out) as payments,
                            sum(internal_in) as internal_in, sum(internal_out) as internal_out
                        from bi.cash_line where entry_date between :from and :to %s group by 1 order by 1 limit %d
                        """.formatted(
                                monthly ? "date_trunc('month', entry_date)::date" : "entry_date",
                                scope.filter("org_unit_id"),
                                ReportRows.FETCH_LIMIT)))
                .param("from", criteria.period().from())
                .param("to", criteria.period().to())
                .query((rs, n) -> new Moved(
                        rs.getObject("start", LocalDate.class),
                        new Flow(
                                BigDecimal.ZERO,
                                rs.getBigDecimal("receipts"),
                                rs.getBigDecimal("payments"),
                                rs.getBigDecimal("internal_in"),
                                rs.getBigDecimal("internal_out"))))
                .list());
        BigDecimal balance = opening;
        List<Group> rows = new ArrayList<>();
        for (Moved move : moved) {
            Flow flow = move.flow().openingAt(balance);
            String key = monthly ? MONTH_KEY.format(move.start()) : move.start().toString();
            rows.add(new Group(
                    key, key, monthly ? "Tháng " + MONTH.format(move.start()) : DAY.format(move.start()), flow));
            balance = flow.closing();
        }
        return List.copyOf(rows);
    }

    /** Số dư tiền cuối ngày trước {@code day}. */
    static BigDecimal balanceBefore(JdbcClient jdbc, LocalDate day, ReportScope scope) {
        return scope.bind(jdbc.sql("select coalesce(sum(debit - credit), 0) from bi.cash_line where entry_date < :day"
                        + scope.filter("org_unit_id")))
                .param("day", day)
                .query(BigDecimal.class)
                .single();
    }
}
