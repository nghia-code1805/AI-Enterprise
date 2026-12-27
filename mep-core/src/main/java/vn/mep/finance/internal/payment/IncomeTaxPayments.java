package vn.mep.finance.internal.payment;

import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.FinanceApi;

/** Cài {@link FinanceApi}: đọc phiếu chi nộp thuế thu nhập doanh nghiệp đã ghi sổ (ADR 0071). */
@Component
class IncomeTaxPayments implements FinanceApi {

    private final JdbcClient jdbc;

    IncomeTaxPayments(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<IncomeTaxPayment> corporateIncomeTaxPayments(int year) {
        return jdbc.sql("""
                        select l.period, p.doc_date, case when p.reversal_of_id is null then l.amount else -l.amount end as amount
                        from fin.payment_tax_line l
                        join fin.payment p on p.tenant_id = l.tenant_id and p.id = l.payment_id
                        where l.tax_type = 'CORPORATE_INCOME' and p.status = 'POSTED' and left(l.period, 4) = :year
                        order by p.doc_date, p.doc_no, l.line_no
                        """)
                .param("year", String.valueOf(year))
                .query((rs, n) -> new IncomeTaxPayment(
                        quarter(rs.getString("period")),
                        rs.getObject("doc_date", LocalDate.class),
                        rs.getBigDecimal("amount")))
                .list();
    }

    private static int quarter(String period) {
        return period.length() == 4 ? 0 : (TaxPeriod.of(period).end().getMonthValue() + 2) / 3;
    }
}
