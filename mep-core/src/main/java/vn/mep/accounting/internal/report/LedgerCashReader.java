package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookAmounts;
import vn.mep.accounting.internal.report.LedgerBookReader.Filter;
import vn.mep.accounting.internal.report.LedgerBookReader.Summary;
import vn.mep.finance.CashLedger;

/** Cài cổng {@link CashLedger} của {@code finance}: cùng phép đọc với sổ quỹ S07a, S08 nên hai nơi luôn ra một số. */
@Component
class LedgerCashReader implements CashLedger {

    private final LedgerBookReader reader;
    private final JdbcClient jdbc;

    LedgerCashReader(LedgerBookReader reader, JdbcClient jdbc) {
        this.reader = reader;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, BigDecimal> balances(Collection<String> accountCodes, LocalDate on) {
        Map<String, BigDecimal> balances = new HashMap<>();
        jdbc.sql("""
                        select l.account_code, sum(l.debit - l.credit) as balance
                        from acc.journal_line l join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                        where l.account_code = any (:codes)
                          and (e.entry_date <= :on or (e.source_type = 'OPENING' and e.entry_date = :nextDay))
                        group by l.account_code
                        """)
                .param("codes", accountCodes.toArray(String[]::new))
                .param("on", on)
                .param("nextDay", on.plusDays(1))
                .query(rs -> {
                    balances.put(rs.getString("account_code"), rs.getBigDecimal("balance"));
                });
        return balances;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Totals totals(String accountCode, LocalDate from, LocalDate to) {
        Summary summary = reader.summary(from, to, new Filter(accountCode, null), false);
        return new Totals(
                net(summary.opening()),
                summary.turnover().debit(),
                summary.turnover().credit(),
                net(summary.closing()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Entry> entries(
            String accountCode, LocalDate from, LocalDate to, BigDecimal opening, @Nullable UUID after, int limit) {
        return reader.lines(from, to, new Filter(accountCode, null), false, false, after, limit).stream()
                .map(line -> new Entry(
                        line.id(),
                        line.entryDate(),
                        line.docType(),
                        line.docId(),
                        line.docNo(),
                        line.description(),
                        line.debit(),
                        line.credit(),
                        opening.add(line.movedBefore()).add(line.debit()).subtract(line.credit())))
                .toList();
    }

    private static BigDecimal net(LedgerBookAmounts amounts) {
        return amounts.debit().subtract(amounts.credit());
    }
}
