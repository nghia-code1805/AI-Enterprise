package vn.mep.accounting.internal.tax;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.report.PreTaxProfit;
import vn.mep.platform.PlatformApi;

/** Phần hệ thống lấy từ sổ cái và các chứng từ thuế đã ghi sổ (ADR 0071). Chạy trong transaction của người gọi. */
@Repository
class IncomeTaxLedgerReader {

    private static final String LINES =
            " from acc.journal_line l join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id ";

    private final JdbcClient jdbc;
    private final PreTaxProfit profit;
    private final PlatformApi platform;

    IncomeTaxLedgerReader(JdbcClient jdbc, PreTaxProfit profit, PlatformApi platform) {
        this.jdbc = jdbc;
        this.profit = profit;
        this.platform = platform;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    IncomeTax.Ledger read(int year, LocalDate to) {
        BigDecimal booked = bookedByQuarter(year).values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal revenue = previousRevenue(year).orElse(null);
        return new IncomeTax.Ledger(
                profit.between(LocalDate.of(year, 1, 1), to),
                booked,
                outsideExpense(year, to),
                revenue,
                revenue == null ? null : rates(to).suggest(revenue));
    }

    /** Số các chứng từ thuế của năm đã ghi sổ theo quý, 0 là chứng từ năm; phiếu đảo trừ ra. */
    @Transactional(propagation = Propagation.MANDATORY)
    Map<Integer, BigDecimal> bookedByQuarter(int year) {
        Map<Integer, BigDecimal> booked = new HashMap<>();
        jdbc.sql("""
                        select coalesce(quarter, 0) as quarter, sum(case when reversal_of_id is null then amount else -amount end) as amount
                        from acc.income_tax_run where fiscal_year = :year and status = 'POSTED' group by quarter
                        """)
                .param("year", year)
                .query((rs, n) -> booked.put(rs.getInt("quarter"), rs.getBigDecimal("amount")))
                .list();
        return booked;
    }

    /** Ngày của bút toán số dư đầu kỳ nếu doanh nghiệp bắt đầu dùng giữa năm {@code year}, không muộn hơn {@code to}. */
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<LocalDate> midYearOpening(int year, LocalDate to) {
        return jdbc.sql("select entry_date from acc.journal_entry where source_type = 'OPENING'"
                        + " and entry_date > :start and entry_date <= :to")
                .param("start", LocalDate.of(year, 1, 1))
                .param("to", to)
                .query(LocalDate.class)
                .optional();
    }

    private BigDecimal outsideExpense(int year, LocalDate to) {
        return jdbc.sql(
                        "select coalesce(sum(l.debit - l.credit), 0)" + LINES
                                + "where l.account_code like '82111%' and e.entry_date between :from and :to"
                                + " and e.source_type not in ('CLOSING', 'OPENING') and e.source_doc_type is distinct from :run")
                .param("from", LocalDate.of(year, 1, 1))
                .param("to", to)
                .param("run", IncomeTaxRun.DOCUMENT_TYPE)
                .query(BigDecimal.class)
                .single();
    }

    /** Doanh thu năm trước (Có 511, 515, 711 trừ phần đảo; không trừ 521); trống khi sổ không có số liệu từ tháng 1 năm trước. */
    private Optional<BigDecimal> previousRevenue(int year) {
        LocalDate from = LocalDate.of(year - 1, 1, 1);
        boolean fullYear = jdbc.sql("select exists (select 1 from acc.journal_entry where entry_date <= :january)")
                .param("january", from.withDayOfMonth(31))
                .query(Boolean.class)
                .single();
        if (!fullYear) {
            return Optional.empty();
        }
        return Optional.of(jdbc.sql("select coalesce(sum(l.credit - l.debit), 0)" + LINES
                        + "where (l.account_code like '511%' or l.account_code like '515%' or l.account_code like '711%')"
                        + " and e.entry_date between :from and :to and e.source_type not in ('CLOSING', 'OPENING')")
                .param("from", from)
                .param("to", LocalDate.of(year - 1, 12, 31))
                .query(BigDecimal.class)
                .single());
    }

    private IncomeTax.Rates rates(LocalDate on) {
        return new IncomeTax.Rates(
                param("cit.rate.micro", on),
                param("cit.revenue.micro", on),
                param("cit.rate.small", on),
                param("cit.revenue.small", on),
                param("cit.rate.standard", on));
    }

    private BigDecimal param(String key, LocalDate on) {
        return platform.legalParam(key, null, on).value();
    }
}
