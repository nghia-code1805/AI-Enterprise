package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.account.AccountReportTag;

/**
 * Đọc sổ cái cho báo cáo tài chính (ADR 0043). Chỉ đọc; chạy trong transaction của người gọi (RLS theo tenant của transaction).
 */
@Repository
class FinancialStatementReader {

    private static final String LINES_OF_ENTRIES = """
            from acc.journal_line l
            join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
            """;

    private final JdbcClient jdbc;

    FinancialStatementReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Tài khoản chi tiết có nhãn báo cáo. */
    @Transactional(propagation = Propagation.MANDATORY)
    ReportTags tags() {
        Map<String, AccountReportTag> tagged = new LinkedHashMap<>();
        jdbc.sql("select code, report_tag from acc.account where report_tag is not null order by code")
                .query((rs, row) ->
                        tagged.put(rs.getString("code"), AccountReportTag.valueOf(rs.getString("report_tag"))))
                .list();
        return new ReportTags(tagged);
    }

    /**
     * Số dư khác 0 theo cặp (số hiệu, đối tượng) cuối ngày {@code asOf}: mọi bút toán (mọi nguồn) hạch toán không muộn hơn
     * {@code asOf}, cộng bút toán số dư đầu kỳ ({@code OPENING}) ghi ngày hôm sau, vì nó là số cuối ngày trước ngày chuyển đổi của
     * hệ thống cũ (ADR 0045): chuyển đổi ngày 01/01 thì cột "đầu năm" của B01 và số 4212 chuyển sang năm nay đọc được số đó.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    List<LedgerRows.Balance> balances(LocalDate asOf) {
        return jdbc.sql("""
                        select l.account_code, l.partner_id, sum(l.debit) - sum(l.credit) as net
                        %s
                        where e.entry_date <= :asOf or (e.source_type = 'OPENING' and e.entry_date = :nextDay)
                        group by l.account_code, l.partner_id
                        having sum(l.debit) - sum(l.credit) <> 0
                        order by l.account_code, l.partner_id
                        """.formatted(LINES_OF_ENTRIES))
                .param("asOf", asOf)
                .param("nextDay", asOf.plusDays(1))
                .query((rs, row) -> new LedgerRows.Balance(
                        rs.getString("account_code"), rs.getObject("partner_id", UUID.class), rs.getBigDecimal("net")))
                .list();
    }

    /** Phát sinh Nợ trừ Có trong kỳ theo số hiệu, loại bút toán kết chuyển ({@code CLOSING}) và số dư đầu kỳ ({@code OPENING}). */
    @Transactional(propagation = Propagation.MANDATORY)
    List<LedgerRows.Turnover> turnover(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        select l.account_code, sum(l.debit) - sum(l.credit) as net
                        %s
                        where e.entry_date between :from and :to and e.source_type not in ('CLOSING', 'OPENING')
                        group by l.account_code
                        having sum(l.debit) - sum(l.credit) <> 0
                        order by l.account_code
                        """.formatted(LINES_OF_ENTRIES))
                .param("from", from)
                .param("to", to)
                .query((rs, row) -> new LedgerRows.Turnover(rs.getString("account_code"), rs.getBigDecimal("net")))
                .list();
    }

    /**
     * Số chuyển lợi nhuận Nợ 4212 / Có 4211 trong kỳ (ADR 0043, mục 5), tính theo từng bút toán: phần nhỏ hơn giữa Nợ 4212 và Có
     * 4211 của bút toán, trừ chiều ngược lại (Nợ 4211 / Có 4212).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    BigDecimal retainedTransfer(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        select coalesce(sum(least(d4212, c4211)) - sum(least(c4212, d4211)), 0)
                        from (
                            select e.id,
                                   sum(case when l.account_code like '4212%%' then l.debit else 0 end) as d4212,
                                   sum(case when l.account_code like '4212%%' then l.credit else 0 end) as c4212,
                                   sum(case when l.account_code like '4211%%' then l.debit else 0 end) as d4211,
                                   sum(case when l.account_code like '4211%%' then l.credit else 0 end) as c4211
                            %s
                            where e.entry_date between :from and :to and e.source_type <> 'OPENING'
                              and (l.account_code like '4211%%' or l.account_code like '4212%%')
                            group by e.id) t
                        """.formatted(LINES_OF_ENTRIES))
                .param("from", from)
                .param("to", to)
                .query(BigDecimal.class)
                .single();
    }

    /**
     * Mọi dòng của các bút toán trong kỳ (trừ {@code OPENING}) có ít nhất một dòng tiền: 111, 112, 113 hoặc tài khoản tương đương
     * tiền. Xếp theo bút toán rồi số dòng. {@code assetDisposalLines}: id các dòng thuộc hóa đơn gắn với lần ghi giảm tài sản.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    List<LedgerRows.EntryLine> cashEntryLines(
            LocalDate from, LocalDate to, ReportTags tags, Set<UUID> assetDisposalLines) {
        List<String> prefixes = cashPrefixes(tags);
        StringBuilder filter = new StringBuilder();
        for (int i = 0; i < prefixes.size(); i++) {
            filter.append(i == 0 ? "" : " or ")
                    .append("starts_with(c.account_code, :p")
                    .append(i)
                    .append(")");
        }
        JdbcClient.StatementSpec statement = jdbc.sql("""
                        select e.id, l.id as line_id, e.source_doc_type, l.account_code, l.debit, l.credit
                        %s
                        where e.entry_date between :from and :to and e.source_type <> 'OPENING'
                          and exists (select 1 from acc.journal_line c
                                      where c.tenant_id = e.tenant_id and c.journal_entry_id = e.id and (%s))
                        order by e.entry_date, e.id, l.line_no
                        """.formatted(LINES_OF_ENTRIES, filter))
                .param("from", from)
                .param("to", to);
        for (int i = 0; i < prefixes.size(); i++) {
            statement = statement.param("p" + i, prefixes.get(i));
        }
        return statement
                .query((rs, row) -> new LedgerRows.EntryLine(
                        rs.getObject("id", UUID.class),
                        rs.getString("source_doc_type"),
                        rs.getString("account_code"),
                        rs.getBigDecimal("debit"),
                        rs.getBigDecimal("credit"),
                        assetDisposalLines.contains(rs.getObject("line_id", UUID.class))))
                .list();
    }

    /**
     * Biến động tiền của bút toán số dư đầu kỳ ({@code OPENING}) ghi sau ngày đầu kỳ, không quá {@code to}: B03 coi nó như số dư
     * trước kỳ. Bút toán ghi đúng ngày {@code from} đã nằm trong {@link #balances} của ngày hôm trước.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    BigDecimal openingCashMovement(LocalDate from, LocalDate to, ReportTags tags) {
        List<LedgerRows.Turnover> rows = jdbc.sql("""
                        select l.account_code, sum(l.debit) - sum(l.credit) as net
                        %s
                        where e.entry_date > :from and e.entry_date <= :to and e.source_type = 'OPENING'
                        group by l.account_code
                        """.formatted(LINES_OF_ENTRIES))
                .param("from", from)
                .param("to", to)
                .query((rs, row) -> new LedgerRows.Turnover(rs.getString("account_code"), rs.getBigDecimal("net")))
                .list();
        return rows.stream()
                .filter(r -> tags.isCash(r.accountCode()))
                .map(LedgerRows.Turnover::net)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Có chứng từ thuế thu nhập doanh nghiệp đã ghi sổ, chưa bị đảo, của quý hoặc năm kết thúc ngày {@code periodEnd} (ADR 0071). */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean hasIncomeTaxRun(LocalDate periodEnd) {
        return jdbc.sql("""
                        select exists (
                            select 1 from acc.income_tax_run r
                            where r.doc_date = :periodEnd and r.status = 'POSTED' and r.reversal_of_id is null
                              and not exists (select 1 from acc.income_tax_run v
                                              where v.tenant_id = r.tenant_id and v.reversal_of_id = r.id and v.status = 'POSTED'))
                        """).param("periodEnd", periodEnd).query(Boolean.class).single();
    }

    /** Mọi kỳ từ tháng {@code fromMonth} đến {@code toMonth} của năm đã có và đã khóa. */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean allPeriodsClosed(int year, int fromMonth, int toMonth) {
        long closed = jdbc.sql("""
                        select count(*) from acc.fiscal_period
                        where fiscal_year = :year and period_no between :fromMonth and :toMonth and status = 'CLOSED'
                        """)
                .param("year", year)
                .param("fromMonth", fromMonth)
                .param("toMonth", toMonth)
                .query(Long.class)
                .single();
        return closed == toMonth - fromMonth + 1;
    }

    private static List<String> cashPrefixes(ReportTags tags) {
        java.util.ArrayList<String> prefixes = new java.util.ArrayList<>(List.of("111", "112", "113"));
        prefixes.addAll(tags.cashEquivalentCodes());
        return prefixes;
    }
}
