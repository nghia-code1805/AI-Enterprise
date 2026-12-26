package vn.mep.finance.internal.payment;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Lệnh chuyển tiền chưa rõ kết quả chứa một phiếu chi: tiền có thể đang trên đường đi nên chưa đảo được phiếu (TK-118). */
@Component
class PendingTransfers {

    private final JdbcClient jdbc;

    PendingTransfers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record PendingTransfer(String orderCode, boolean exported) {}

    /** Lệnh còn hiệu lực chứa phiếu mà sao kê chưa khớp lệnh hay phiếu. Gọi dưới khóa {@code FinanceLocks.BANK_SETTLEMENT}. */
    Optional<PendingTransfer> of(UUID paymentId) {
        return jdbc.sql("""
                        select o.code, o.status = 'EXPORTED' as exported
                        from fin.transfer_order_line t join fin.transfer_order o on o.id = t.transfer_order_id
                        where t.payment_id = :id and t.status = 'ACTIVE' and not exists (
                            select 1 from fin.bank_statement_line b
                            where (b.matched_doc_type = 'TRANSFER_ORDER' and b.matched_doc_id = o.id)
                               or (b.matched_doc_type = 'PAYMENT' and b.matched_doc_id = t.payment_id))
                        """)
                .param("id", paymentId)
                .query((rs, n) -> new PendingTransfer(rs.getString("code"), rs.getBoolean("exported")))
                .optional();
    }
}
