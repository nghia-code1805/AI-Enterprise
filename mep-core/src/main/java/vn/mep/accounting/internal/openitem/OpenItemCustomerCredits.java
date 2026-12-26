package vn.mep.accounting.internal.openitem;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.CustomerCredits;

/** Cài cổng {@link CustomerCredits} của {@code finance} (ADR 0069) từ {@code acc.open_item} tài khoản cấp 1 131. */
@Component
class OpenItemCustomerCredits implements CustomerCredits {

    private static final String OPEN = " from acc.open_item where partner_type = 'CUSTOMER' and partner_id = :customer"
            + " and system_code = '131' and status = 'OPEN'";

    private final JdbcClient jdbc;

    OpenItemCustomerCredits(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Credit> creditsOf(UUID customerId) {
        return jdbc.sql(
                        "select source_doc_type, source_doc_id,"
                                + " case when count(distinct source_doc_no) = 1 then min(source_doc_no) end as doc_no,"
                                + " min(doc_date) as doc_date, sum(open_amount) as open_amount"
                                + OPEN
                                + " and side = 'CREDIT' group by source_doc_type, source_doc_id order by min(doc_date), source_doc_id")
                .param("customer", customerId)
                .query((rs, n) -> new Credit(
                        rs.getString("source_doc_type"),
                        rs.getObject("source_doc_id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("doc_date", LocalDate.class),
                        rs.getBigDecimal("open_amount")))
                .list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal debtOf(UUID customerId) {
        return jdbc.sql("select coalesce(sum(open_amount), 0)" + OPEN + " and side = 'DEBIT'")
                .param("customer", customerId)
                .query(BigDecimal.class)
                .single();
    }
}
