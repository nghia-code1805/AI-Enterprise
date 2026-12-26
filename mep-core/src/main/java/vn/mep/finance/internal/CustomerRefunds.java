package vn.mep.finance.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.finance.CustomerCredits;
import vn.mep.finance.CustomerCredits.Credit;

/**
 * Số còn trả lại được cho khách hàng theo từng chứng từ (ADR 0069): số dư bên Có 131 trừ phần các phiếu chi khác đang giữ. Phiếu chi chờ
 * duyệt, hoặc đã duyệt mà chưa ghi sổ, giữ số của nó; ghi sổ xong thì số dư 131 đã giảm nên thôi giữ.
 * <p>
 * Phiếu thu đang có phiếu đảo thì không trả từ nó được, và phiếu thu đã trả lại khách thì chưa đảo được: tiền chỉ đi ra một lần. Hai bên xếp
 * hàng ở {@link #lock}.
 */
@Component
public class CustomerRefunds {

    private final CustomerCredits credits;
    private final FinanceLocks locks;
    private final JdbcClient jdbc;

    CustomerRefunds(CustomerCredits credits, FinanceLocks locks, JdbcClient jdbc) {
        this.credits = credits;
        this.locks = locks;
        this.jdbc = jdbc;
    }

    /**
     * Một khoản doanh nghiệp đang nợ khách.
     *
     * @param heldAmount      phần phiếu chi khác đang giữ
     * @param availableAmount số còn chi được; bằng 0 khi phiếu thu đang có phiếu đảo
     */
    public record Refundable(
            String docType,
            UUID docId,
            @Nullable String docNo,
            LocalDate docDate,
            BigDecimal openAmount,
            BigDecimal heldAmount,
            BigDecimal availableAmount) {}

    /** Khóa theo khách hàng tới hết transaction: lấy trước khi đọc số dư để quyết định. */
    public void lock(UUID customerId) {
        locks.lock("fin.customer_refund:" + customerId);
    }

    /** @param exceptPayment phiếu đang xét, không tự giữ chỗ của chính nó */
    public List<Refundable> refundable(UUID customerId, @Nullable UUID exceptPayment) {
        // Đọc phần đang giữ trước số dư: phiếu ghi sổ chen vào giữa hai lần đọc thì bị trừ hai lần chứ không bao giờ bị
        // bỏ sót.
        Map<UUID, BigDecimal> held = heldBy(customerId, exceptPayment);
        return credits.creditsOf(customerId).stream()
                .map(credit -> refundable(credit, held.getOrDefault(credit.docId(), BigDecimal.ZERO)))
                .toList();
    }

    public BigDecimal debtOf(UUID customerId) {
        return credits.debtOf(customerId);
    }

    /** Phiếu chi đang trả lại tiền của phiếu thu này, từ lúc chờ duyệt tới khi phiếu đảo của nó ghi sổ. */
    public Optional<String> refundOf(UUID receiptId) {
        return jdbc.sql("""
                        select coalesce(p.doc_no, 'đang chờ duyệt') from fin.payment p join fin.payment_line l on l.payment_id = p.id
                        where p.kind = 'CUSTOMER_REFUND' and p.reversal_of_id is null and p.status <> 'DRAFT' and l.settle_doc_id = :receipt
                          and not exists (select 1 from fin.payment x where x.reversal_of_id = p.id and x.status = 'POSTED')
                        order by p.doc_no nulls last limit 1
                        """).param("receipt", receiptId).query(String.class).optional();
    }

    private Refundable refundable(Credit credit, BigDecimal held) {
        BigDecimal available = beingReversed(credit.docId())
                ? BigDecimal.ZERO
                : credit.openAmount().subtract(held).max(BigDecimal.ZERO);
        return new Refundable(
                credit.docType(),
                credit.docId(),
                credit.docNo(),
                credit.docDate(),
                credit.openAmount(),
                held,
                available);
    }

    private Map<UUID, BigDecimal> heldBy(UUID customerId, @Nullable UUID exceptPayment) {
        record Held(UUID docId, BigDecimal amount) {}
        Map<UUID, BigDecimal> held = new HashMap<>();
        jdbc.sql("""
                        select l.settle_doc_id, sum(l.amount) as amount
                        from fin.payment p join fin.payment_line l on l.payment_id = p.id
                        where p.customer_id = :customer and p.reversal_of_id is null
                          and p.status in ('PENDING_APPROVAL', 'APPROVED') and p.id is distinct from cast(:self as uuid)
                        group by l.settle_doc_id
                        """)
                .param("customer", customerId)
                .param("self", exceptPayment)
                .query((rs, n) -> new Held(rs.getObject(1, UUID.class), rs.getBigDecimal(2)))
                .list()
                .forEach(row -> held.put(row.docId(), Objects.requireNonNull(row.amount())));
        return held;
    }

    private boolean beingReversed(UUID docId) {
        return jdbc.sql("select exists (select 1 from fin.receipt where reversal_of_id = :id)")
                .param("id", docId)
                .query(Boolean.class)
                .single();
    }
}
