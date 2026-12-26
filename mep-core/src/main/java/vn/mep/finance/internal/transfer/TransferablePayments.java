package vn.mep.finance.internal.transfer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.finance.internal.payment.PaymentKind;

/**
 * Phiếu chi nhìn từ phía lệnh chuyển tiền: phiếu nào còn đưa vào lệnh được, phiếu nào ngân hàng đã trả. Đọc để quyết định thì gọi dưới khóa
 * {@link vn.mep.finance.internal.FinanceLocks#BANK_SETTLEMENT}.
 */
@Component
class TransferablePayments {

    /** Số phiếu tối đa trong danh sách chọn. */
    private static final int LIMIT = 500;

    private static final String SETTLED =
            "exists (select 1 from fin.bank_statement_line b where b.matched_doc_type = 'PAYMENT'"
                    + " and b.matched_doc_id = p.id)";
    private static final String IN_ORDER =
            "exists (select 1 from fin.transfer_order_line t where t.payment_id = p.id and t.status = 'ACTIVE')";

    /** Phiếu đảo, và phiếu đã có phiếu đảo kể cả còn nháp (ADR 0067). */
    private static final String REVERSAL =
            "(p.reversal_of_id is not null" + " or exists (select 1 from fin.payment x where x.reversal_of_id = p.id))";

    private final JdbcClient jdbc;

    TransferablePayments(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Candidate(
            UUID id,
            String docNo,
            LocalDate docDate,
            PaymentKind kind,
            String payeeName,
            BigDecimal amount,
            String description) {}

    /** Phiếu của quỹ đưa vào lệnh được, cũ trước. */
    List<Candidate> candidates(UUID cashAccountId) {
        return jdbc.sql("select p.id, p.doc_no, p.doc_date, p.kind, p.payee_name, p.amount, p.description"
                        + " from fin.payment p join fin.cash_account c on c.id = p.cash_account_id and c.kind = 'BANK'"
                        + " where p.cash_account_id = :cash and p.status in ('APPROVED', 'POSTED')"
                        + " and p.kind in ('SUPPLIER', 'CUSTOMER_REFUND', 'SALARY', 'SALARY_ADVANCE') and not "
                        + SETTLED + " and not "
                        + IN_ORDER + " and not " + REVERSAL + " order by p.doc_date, p.doc_no limit " + LIMIT)
                .param("cash", cashAccountId)
                .query((rs, n) -> new Candidate(
                        rs.getObject("id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("doc_date", LocalDate.class),
                        PaymentKind.valueOf(rs.getString("kind")),
                        rs.getString("payee_name"),
                        rs.getBigDecimal("amount"),
                        rs.getString("description")))
                .list();
    }

    /** Các phiếu đang nằm trong một lệnh còn hiệu lực. */
    Set<UUID> inOrder(Collection<UUID> paymentIds) {
        return matching(IN_ORDER, paymentIds);
    }

    /** Các phiếu đảo hoặc đã có phiếu đảo. */
    Set<UUID> reversed(Collection<UUID> paymentIds) {
        return matching(REVERSAL, paymentIds);
    }

    /** Các phiếu đã khớp riêng với sao kê. */
    Set<UUID> settled(Collection<UUID> paymentIds) {
        return matching(SETTLED, paymentIds);
    }

    /** Sao kê đã có dòng khớp cả lệnh. */
    boolean orderSettled(UUID orderId) {
        return jdbc.sql("select exists (select 1 from fin.bank_statement_line b"
                        + " where b.matched_doc_type = 'TRANSFER_ORDER' and b.matched_doc_id = :id)")
                .param("id", orderId)
                .query(Boolean.class)
                .single();
    }

    private Set<UUID> matching(String condition, Collection<UUID> paymentIds) {
        if (paymentIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("select p.id from fin.payment p where p.id in (:ids) and " + condition)
                .param("ids", paymentIds)
                .query(UUID.class)
                .list());
    }
}
