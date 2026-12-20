package vn.mep.accounting.internal.vat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đọc số dư lũy kế (Nợ trừ Có) của các tài khoản thuế GTGT từ sổ cái đến một ngày. Chỉ đọc; chạy trong transaction của người gọi
 * (RLS theo tenant của transaction).
 */
@Component
class VatBalanceReader {

    private final JdbcClient jdbc;

    VatBalanceReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Số dư theo số hiệu của mọi tài khoản 133… và 33311… có bút toán hạch toán không muộn hơn {@code asOf}. */
    @Transactional(propagation = Propagation.MANDATORY)
    Map<String, BigDecimal> balances(LocalDate asOf) {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        jdbc.sql("""
                        select l.account_code as account, sum(l.debit) - sum(l.credit) as net
                        from acc.journal_line l
                        join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                        where (l.account_code like :input or l.account_code like :output) and e.entry_date <= :asOf
                        group by l.account_code
                        order by l.account_code
                        """)
                .param("input", VatDeduction.INPUT_PREFIX + "%")
                .param("output", VatDeduction.OUTPUT_PREFIX + "%")
                .param("asOf", asOf)
                .query((rs, row) -> {
                    result.put(rs.getString("account"), rs.getBigDecimal("net"));
                    return row;
                })
                .list();
        return result;
    }
}
