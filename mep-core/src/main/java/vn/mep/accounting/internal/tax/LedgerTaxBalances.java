package vn.mep.accounting.internal.tax;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.TaxBalances;
import vn.mep.finance.events.SupplierPaymentMade;

/**
 * Cài cổng {@link TaxBalances} của {@code finance} (ADR 0071) từ sổ cái. Bút toán số dư đầu kỳ ghi ngày hôm sau cuối kỳ được tính vào kỳ, như báo cáo
 * tài chính (ADR 0045).
 */
@Component
class LedgerTaxBalances implements TaxBalances {

    private static final String UP_TO_PERIOD_END =
            "(e.entry_date <= :end or (e.source_type = 'OPENING' and e.entry_date = :next))";

    private static final String LINES =
            " from acc.journal_line l join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id ";

    private final JdbcClient jdbc;

    LedgerTaxBalances(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Due> duesAt(LocalDate periodEnd) {
        return jdbc.sql("select l.account_code, sum(l.credit - l.debit) as due"
                        + LINES
                        + "where l.account_code like '333%' and (" + UP_TO_PERIOD_END
                        + " or (e.entry_date > :end and e.source_doc_type = :payment))"
                        + " group by l.account_code having sum(l.credit - l.debit) <> 0 order by l.account_code")
                .param("end", periodEnd)
                .param("next", periodEnd.plusDays(1))
                .param("payment", SupplierPaymentMade.DOCUMENT_TYPE)
                .query((rs, n) -> new Due(rs.getString("account_code"), rs.getBigDecimal("due")))
                .list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal undeductedVat(LocalDate periodEnd) {
        return jdbc.sql(
                        "select case when coalesce(sum(l.credit - l.debit) filter (where l.account_code like '33311%'), 0) > 0"
                                + " then greatest(coalesce(sum(l.debit - l.credit) filter (where l.account_code like '133%'), 0), 0)"
                                + " else 0 end"
                                + LINES
                                + "where (l.account_code like '33311%' or l.account_code like '133%') and "
                                + UP_TO_PERIOD_END)
                .param("end", periodEnd)
                .param("next", periodEnd.plusDays(1))
                .query(BigDecimal.class)
                .single();
    }
}
