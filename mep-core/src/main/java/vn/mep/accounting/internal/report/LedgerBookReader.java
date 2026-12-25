package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookAccount;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookAmounts;
import vn.mep.accounting.internal.report.LedgerBook.TrialBalanceRow;

/**
 * Đọc sổ cái cho sổ kế toán. Chạy trong transaction của người gọi. Bút toán {@code OPENING} là số dư trước ngày chuyển đổi chứ không phải
 * phát sinh, như {@link FinancialStatementReader#balances}.
 */
@Repository
class LedgerBookReader {

    private static final String LEDGER = """
            from acc.journal_line l
                join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
            """;

    /** Các dòng đối diện gom theo số hiệu, và số dòng cùng bên với dòng đang xét. */
    private static final String COUNTER_COLUMNS = ", c.accounts, c.amounts, s.same_side";

    private static final String COUNTERS = """
            cross join lateral (
                select array_agg(g.account_code order by g.first_no) as accounts, array_agg(g.amount order by g.first_no) as amounts
                from (select o.account_code, sum(o.debit + o.credit) as amount, min(o.line_no) as first_no from acc.journal_line o
                    where o.tenant_id = p.tenant_id and o.journal_entry_id = p.journal_entry_id and (o.debit > 0) <> (p.debit > 0)
                    group by o.account_code) g) c
            cross join lateral (select count(*) as same_side from acc.journal_line o
                where o.tenant_id = p.tenant_id and o.journal_entry_id = p.journal_entry_id and (o.debit > 0) = (p.debit > 0)) s
            """;

    private final JdbcClient jdbc;

    LedgerBookReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Dòng sổ cái cần cho một sổ.
     *
     * @param accountCode số hiệu; lấy cả tài khoản con. Trống là mọi tài khoản
     */
    record Filter(@Nullable String accountCode, @Nullable UUID partnerId) {

        static final Filter ALL = new Filter(null, null);

        String sql() {
            return (accountCode == null ? "" : " and starts_with(l.account_code, :account)")
                    + (partnerId == null ? "" : " and l.partner_id = :partner");
        }

        JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement) {
            JdbcClient.StatementSpec bound = accountCode == null ? statement : statement.param("account", accountCode);
            return partnerId == null ? bound : bound.param("partner", partnerId);
        }
    }

    /**
     * Một dòng bút toán theo thứ tự của Nhật ký chung.
     *
     * @param journalNo       số thứ tự trong năm; chỉ đúng khi đọc với {@code numbered}
     * @param movedBefore     phát sinh Nợ trừ Có của các dòng trước nó trong khoảng
     * @param counterAccounts số hiệu của bên kia, theo thứ tự dòng
     * @param counterAmounts  số tiền của từng số hiệu đó
     * @param sameSide        số dòng cùng bên với dòng này, kể cả nó
     */
    record Line(
            UUID id,
            UUID entryId,
            LocalDate entryDate,
            String docType,
            UUID docId,
            @Nullable String docNo,
            String description,
            String accountCode,
            BigDecimal debit,
            BigDecimal credit,
            long journalNo,
            BigDecimal movedBefore,
            List<String> counterAccounts,
            List<BigDecimal> counterAmounts,
            long sameSide) {}

    /** Đầu kỳ, phát sinh, cuối kỳ. */
    record Summary(LedgerBookAmounts opening, LedgerBookAmounts turnover, LedgerBookAmounts closing) {}

    /** Tài khoản chi tiết của doanh nghiệp hoặc tài khoản của danh mục, không phân biệt hoa thường. */
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<LedgerBookAccount> account(String code) {
        return jdbc.sql("""
                        select code, name from acc.account where lower(code) = lower(:code)
                        union all select code, name from acc.system_account where code = :code
                        """)
                .param("code", code)
                .query((rs, n) -> new LedgerBookAccount(rs.getString("code"), rs.getString("name")))
                .optional();
    }

    /** Số dư và phát sinh của cả phần đang xem; {@code twoSided} thì số dư 131, 331 không bù trừ giữa các đối tượng. */
    @Transactional(propagation = Propagation.MANDATORY)
    Summary summary(LocalDate from, LocalDate to, Filter filter, boolean twoSided) {
        return balances("''", from, to, filter, twoSided, "", (rs, n) -> summary(rs)).stream()
                .findFirst()
                .orElse(new Summary(LedgerBookAmounts.ZERO, LedgerBookAmounts.ZERO, LedgerBookAmounts.ZERO));
    }

    /** Bảng cân đối số phát sinh: mỗi số hiệu có số dư hoặc phát sinh một dòng. */
    @Transactional(propagation = Propagation.MANDATORY)
    List<TrialBalanceRow> trialBalance(LocalDate from, LocalDate to) {
        return balances("l.account_code", from, to, Filter.ALL, true, """
                        left join acc.account a on a.code = t.group_key left join acc.system_account s on s.code = t.group_key
                        """, (rs, n) -> {
            Summary summary = summary(rs);
            return new TrialBalanceRow(
                    rs.getString("group_key"),
                    rs.getString("name"),
                    summary.opening(),
                    summary.turnover(),
                    summary.closing());
        });
    }

    private <T> List<T> balances(
            String groupKey,
            LocalDate from,
            LocalDate to,
            Filter filter,
            boolean twoSided,
            String names,
            RowMapper<T> mapper) {
        String partner = twoSided ? "case when l.system_code in ('131', '331') then l.partner_id end" : "null::uuid";
        return filter.bind(jdbc.sql("""
                        with nets as (
                            select %1$s as group_key, %2$s as partner,
                                sum(case when e.entry_date < :from or e.source_type = 'OPENING' then l.debit - l.credit else 0 end) as opening,
                                sum(case when e.entry_date < :from or e.source_type = 'OPENING' then 0 else l.debit end) as debit,
                                sum(case when e.entry_date < :from or e.source_type = 'OPENING' then 0 else l.credit end) as credit
                            %3$s where (e.entry_date <= :to or (e.source_type = 'OPENING' and e.entry_date = :nextDay)) %4$s
                            group by 1, 2),
                        t as (
                            select group_key, sum(greatest(opening, 0)) as opening_debit, sum(greatest(-opening, 0)) as opening_credit,
                                sum(debit) as debit, sum(credit) as credit, sum(greatest(opening + debit - credit, 0)) as closing_debit,
                                sum(greatest(credit - debit - opening, 0)) as closing_credit
                            from nets group by group_key
                            having bool_or(opening <> 0 or debit <> 0 or credit <> 0))
                        select t.*, %5$s as name from t %6$s order by t.group_key
                        """.formatted(
                                groupKey,
                                partner,
                                LEDGER,
                                filter.sql(),
                                names.isEmpty() ? "''" : "coalesce(a.name, s.name)",
                                names)))
                .param("from", from)
                .param("to", to)
                .param("nextDay", to.plusDays(1))
                .query(mapper)
                .list();
    }

    private static Summary summary(ResultSet rs) throws SQLException {
        return new Summary(
                new LedgerBookAmounts(rs.getBigDecimal("opening_debit"), rs.getBigDecimal("opening_credit")),
                new LedgerBookAmounts(rs.getBigDecimal("debit"), rs.getBigDecimal("credit")),
                new LedgerBookAmounts(rs.getBigDecimal("closing_debit"), rs.getBigDecimal("closing_credit")));
    }

    /** Cộng phát sinh từ {@code from} đến {@code to}; 0 khi khoảng rỗng. */
    @Transactional(propagation = Propagation.MANDATORY)
    LedgerBookAmounts turnover(LocalDate from, LocalDate to, Filter filter) {
        return filter.bind(jdbc.sql("""
                        select coalesce(sum(l.debit), 0) as debit, coalesce(sum(l.credit), 0) as credit
                        %s where e.entry_date between :from and :to and e.source_type <> 'OPENING' %s
                        """.formatted(LEDGER, filter.sql())))
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new LedgerBookAmounts(rs.getBigDecimal("debit"), rs.getBigDecimal("credit")))
                .single();
    }

    /**
     * Tối đa {@code limit} dòng sau dòng {@code after}, theo ngày hạch toán, giờ ghi sổ, số dòng.
     *
     * @param numbered đánh số thứ tự trên mọi dòng của năm; không thì chỉ đọc các dòng cần
     * @param counters đọc tài khoản đối ứng
     */
    @Transactional(propagation = Propagation.MANDATORY)
    List<Line> lines(
            LocalDate from,
            LocalDate to,
            Filter filter,
            boolean numbered,
            boolean counters,
            @Nullable UUID after,
            int limit) {
        return filter.bind(jdbc.sql("""
                        with ordered as (
                            select l.tenant_id, l.id, l.journal_entry_id, l.account_code, l.partner_id, l.debit, l.credit, e.entry_date,
                                coalesce(l.description, e.description) as description, e.source_doc_type, e.source_doc_id, e.source_doc_no,
                                row_number() over (order by e.entry_date, e.created_at, e.id, l.line_no) as journal_no
                            %1$s where e.entry_date between :start and :to and e.source_type <> 'OPENING' %2$s),
                        picked as (
                            select l.*, sum(l.debit - l.credit) over (order by l.journal_no) - l.debit + l.credit as moved_before
                            from ordered l where l.entry_date >= :from %3$s),
                        page as (
                            select * from picked
                            where journal_no > coalesce((select a.journal_no from picked a where a.id = cast(:after as uuid)), 0)
                            order by journal_no limit :limit)
                        select p.* %4$s from page p %5$s order by p.journal_no
                        """.formatted(
                                LEDGER,
                                numbered ? "" : filter.sql(),
                                filter.sql(),
                                counters ? COUNTER_COLUMNS : "",
                                counters ? COUNTERS : "")))
                .param("start", numbered ? from.withDayOfYear(1) : from)
                .param("from", from)
                .param("to", to)
                .param("after", after)
                .param("limit", limit)
                .query((rs, n) -> new Line(
                        rs.getObject("id", UUID.class),
                        rs.getObject("journal_entry_id", UUID.class),
                        rs.getObject("entry_date", LocalDate.class),
                        rs.getString("source_doc_type"),
                        rs.getObject("source_doc_id", UUID.class),
                        rs.getString("source_doc_no"),
                        rs.getString("description"),
                        rs.getString("account_code"),
                        rs.getBigDecimal("debit"),
                        rs.getBigDecimal("credit"),
                        rs.getLong("journal_no"),
                        rs.getBigDecimal("moved_before"),
                        counters ? List.of((String[]) rs.getArray("accounts").getArray()) : List.of(),
                        counters ? List.of((BigDecimal[]) rs.getArray("amounts").getArray()) : List.of(),
                        counters ? rs.getLong("same_side") : 0))
                .list();
    }
}
