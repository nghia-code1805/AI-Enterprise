package vn.mep.accounting.internal.closing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đọc số dư lũy kế (Nợ trừ Có) của các tài khoản kết chuyển ({@link Closing#ALL_PREFIXES}) từ sổ cái đến một ngày. Chỉ đọc; chạy trong
 * transaction của người gọi (RLS theo tenant của transaction).
 */
@Component
public class ClosingBalanceReader {

    private final JdbcClient jdbc;

    ClosingBalanceReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Số dư khác 0 theo số hiệu (xếp theo số hiệu) của bút toán hạch toán không muộn hơn {@code asOf}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, BigDecimal> balances(LocalDate asOf) {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        // Một điều kiện like cho mỗi tiền tố (như số dư thuế GTGT), để chỉ mục theo số hiệu tài khoản dùng được.
        StringBuilder filter = new StringBuilder();
        for (int i = 0; i < Closing.ALL_PREFIXES.size(); i++) {
            filter.append(i == 0 ? "" : " or ").append("l.account_code like :p").append(i);
        }
        JdbcClient.StatementSpec statement = jdbc.sql("""
                        select l.account_code as account, sum(l.debit) - sum(l.credit) as net
                        from acc.journal_line l
                        join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
                        where (%s) and e.entry_date <= :asOf
                        group by l.account_code
                        having sum(l.debit) - sum(l.credit) <> 0
                        order by l.account_code
                        """.formatted(filter)).param("asOf", asOf);
        for (int i = 0; i < Closing.ALL_PREFIXES.size(); i++) {
            statement = statement.param("p" + i, Closing.ALL_PREFIXES.get(i) + "%");
        }
        statement
                .query((rs, row) -> {
                    result.put(rs.getString("account"), rs.getBigDecimal("net"));
                    return row;
                })
                .list();
        return result;
    }
}
