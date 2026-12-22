package vn.mep.accounting.internal.fx;

import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đọc số dư lũy kế theo cặp (tài khoản, ngoại tệ) của các dòng sổ cái mang ngoại tệ đến một ngày (ADR 0041): số dư ngoại tệ là tổng số
 * ngoại tệ bên Nợ trừ bên Có, số dư VND là tổng Nợ trừ Có của chính các dòng đó (dòng VND thuần không lẫn vào). Chỉ đọc; chạy trong
 * transaction của người gọi (RLS theo tenant của transaction).
 */
@Component
class FxBalanceReader {

    private final JdbcClient jdbc;

    FxBalanceReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Số dư theo cặp của mọi dòng mang ngoại tệ có ngày hạch toán không muộn hơn {@code asOf}. */
    @Transactional(propagation = Propagation.MANDATORY)
    List<FxRevaluation.Balance> balances(LocalDate asOf) {
        return jdbc.sql("""
                        select l.account_code, l.currency,
                               sum(case when l.debit > 0 then l.fx_amount else -l.fx_amount end) as fx,
                               sum(l.debit) - sum(l.credit) as vnd
                        from acc.journal_line l
                        join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                        where l.currency is not null and e.entry_date <= :asOf
                        group by l.account_code, l.currency
                        order by l.account_code, l.currency
                        """)
                .param("asOf", asOf)
                .query((rs, row) -> new FxRevaluation.Balance(
                        rs.getString("account_code"),
                        rs.getString("currency"),
                        rs.getBigDecimal("fx").setScale(3),
                        rs.getBigDecimal("vnd")))
                .list();
    }
}
