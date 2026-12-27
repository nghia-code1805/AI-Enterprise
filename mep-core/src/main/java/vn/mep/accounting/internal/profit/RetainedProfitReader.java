package vn.mep.accounting.internal.profit;

import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Đọc từ sổ cái số lợi nhuận còn phải chuyển sang 4211 đầu năm (ADR 0071). */
@Repository
class RetainedProfitReader {

    private final JdbcClient jdbc;

    RetainedProfitReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Mỗi tài khoản 4212 còn phải chuyển trong năm {@code year}, theo số hiệu: số dư cuối năm trước cộng phát sinh 4212 của các bút toán chuyển trong
     * năm. Bút toán chuyển là bút toán có cả dòng 4212 lẫn dòng 4211, kể cả phiếu kế toán ghi tay và bút toán đảo. Bút toán số dư đầu kỳ ghi ngày 01/01
     * là số dư cuối năm trước (ADR 0045).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    List<ProfitTransferLine.Content> outstanding(int year) {
        return jdbc.sql("""
                        select account_code, sum(balance) as balance, sum(transferred) as transferred
                        from (
                            select l.account_code,
                                   case when e.entry_date < :start or e.source_type = 'OPENING' then l.debit - l.credit else 0 end as balance,
                                   case when e.entry_date >= :start and e.source_type <> 'OPENING' then l.debit - l.credit else 0 end as transferred
                            from acc.journal_line l
                            join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                            where l.account_code like '4212%'
                              and (e.entry_date < :start
                                   or (e.source_type = 'OPENING' and e.entry_date = :start)
                                   or (e.source_type <> 'OPENING' and e.entry_date between :start and :end
                                       and exists (select 1 from acc.journal_line c
                                                   where c.tenant_id = e.tenant_id and c.journal_entry_id = e.id
                                                     and c.account_code like '4211%')))) t
                        group by account_code
                        having sum(balance) + sum(transferred) <> 0
                        order by account_code
                        """)
                .param("start", LocalDate.of(year, 1, 1))
                .param("end", LocalDate.of(year, 12, 31))
                .query((rs, n) -> new ProfitTransferLine.Content(
                        rs.getString("account_code"), rs.getBigDecimal("balance"), rs.getBigDecimal("transferred")))
                .list();
    }
}
