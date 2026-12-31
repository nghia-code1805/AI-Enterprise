package vn.mep.finance.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.finance.PartnerBalances;
import vn.mep.finance.PartnerBalances.Item;
import vn.mep.finance.PartnerBalances.Side;
import vn.mep.finance.PartnerBalances.Target;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Số còn đóng được của từng khoản công nợ bằng phiếu thu, phiếu chi (ADR 0036, 0069): số còn mở trên sổ trừ phần các phiếu khác đang giữ. Phiếu
 * chờ duyệt, hoặc đã duyệt mà chưa ghi sổ, giữ số của nó; ghi sổ xong thì số còn mở đã giảm nên thôi giữ.
 * <p>
 * Phiếu thu đang có phiếu đảo thì không trả tiền cho khách từ nó được, và phiếu thu đã trả lại khách thì chưa đảo được: tiền chỉ đi ra một lần.
 * Mọi quyết định xếp hàng ở {@link #lock}.
 */
@Component
public class PartnerDebts {

    /** Loại chứng từ được đóng theo chứng từ, theo bên công nợ; loại khác thì chọn từng khoản mở. */
    private static final Map<Side, Set<String>> BY_DOCUMENT = Map.of(
            Side.CUSTOMER_DEBT, Set.of("JOURNAL_VOUCHER", "SALES_INVOICE"),
            Side.CUSTOMER_CREDIT, Set.of("RECEIPT", "SALES_RETURN", "JOURNAL_VOUCHER"),
            Side.SUPPLIER_DEBT, Set.of("JOURNAL_VOUCHER", "SUPPLIER_INVOICE"),
            Side.SUPPLIER_CREDIT, Set.of("SUPPLIER_CREDIT_NOTE"));

    private static final String HELD_BY_PAYMENTS = """
            select l.settle_doc_type, l.settle_doc_id, sum(l.amount)
            from fin.payment p join fin.payment_line l on l.payment_id = p.id
            where p.kind = :kind and coalesce(p.customer_id, p.supplier_id) = :partner and p.reversal_of_id is null
              and p.status in ('PENDING_APPROVAL', 'APPROVED') and p.id is distinct from cast(:self as uuid)
            group by 1, 2
            """;

    private static final String HELD_BY_RECEIPTS = """
            select l.settle_doc_type, l.settle_doc_id, sum(l.amount)
            from fin.receipt p join fin.receipt_line l on l.receipt_id = p.id
            where p.kind = :kind and coalesce(p.customer_id, p.supplier_id) = :partner and p.reversal_of_id is null
              and p.status in ('PENDING_APPROVAL', 'APPROVED') and p.id is distinct from cast(:self as uuid)
            group by 1, 2
            """;

    private final PartnerBalances balances;
    private final FinanceLocks locks;
    private final JdbcClient jdbc;

    PartnerDebts(PartnerBalances balances, FinanceLocks locks, JdbcClient jdbc) {
        this.balances = balances;
        this.locks = locks;
        this.jdbc = jdbc;
    }

    /**
     * Một khoản công nợ còn mở.
     *
     * @param settleDocType   loại ghi ở dòng phiếu: loại chứng từ, hoặc {@link PartnerBalances#OPEN_ITEM}
     * @param settleDocId     id ghi ở dòng phiếu
     * @param sourceDocType   loại chứng từ sinh ra khoản nợ
     * @param heldAmount      phần phiếu khác đang giữ
     * @param availableAmount số còn đóng được; bằng 0 khi phiếu thu đang có phiếu đảo
     */
    public record Debt(
            String settleDocType,
            UUID settleDocId,
            String sourceDocType,
            UUID sourceDocId,
            @Nullable String docNo,
            LocalDate docDate,
            @Nullable LocalDate dueDate,
            BigDecimal openAmount,
            BigDecimal heldAmount,
            BigDecimal availableAmount) {}

    /** Một dòng phân bổ của phiếu. */
    public record Line(String settleDocType, UUID settleDocId, BigDecimal amount) {}

    private record Key(String type, UUID id) {}

    /** Loại chứng từ mà dòng phiếu nêu được. */
    public static boolean accepts(Side side, String settleDocType) {
        return settleDocType.equals(PartnerBalances.OPEN_ITEM)
                || Objects.requireNonNull(BY_DOCUMENT.get(side)).contains(settleDocType);
    }

    /** Khóa theo đối tác tới hết transaction: lấy trước khi đọc số dư để quyết định. */
    public void lock(UUID partnerId) {
        locks.lock("fin.partner_debt:" + partnerId);
    }

    /** @param except phiếu đang xét, không tự giữ chỗ của chính nó */
    public List<Debt> open(Side side, UUID partnerId, @Nullable UUID except) {
        // Đọc phần đang giữ trước số dư: phiếu ghi sổ chen vào giữa hai lần đọc thì bị trừ hai lần chứ không bao giờ bị
        // bỏ sót.
        Map<Key, BigDecimal> held = heldBy(side, partnerId, except);
        return balances.openItems(side, partnerId, Objects.requireNonNull(BY_DOCUMENT.get(side))).stream()
                .map(item -> debt(
                        side,
                        item,
                        held.getOrDefault(new Key(item.settleDocType(), item.settleDocId()), BigDecimal.ZERO)))
                .toList();
    }

    public BigDecimal total(Side side, UUID partnerId) {
        return balances.total(side, partnerId);
    }

    /**
     * Mọi dòng của phiếu không vượt số còn đóng được, xét dưới khóa theo đối tác; gọi lúc trình và mỗi lần duyệt nên hai phiếu không cùng đóng
     * một khoản. Trả tiền khách hàng thì khoản phải có trên sổ; các bên khác thì chứng từ chưa vào sổ được bỏ qua
     * ({@link #warnings}), vì hai chứng từ có thể vào sổ theo thứ tự bất kỳ.
     *
     * @throws BusinessException {@code REFUND_EXCEEDS_CREDIT}, {@code EXCEEDS_OPEN_AMOUNT}
     */
    public void requireCovered(Side side, UUID partnerId, UUID documentId, List<Line> lines) {
        lock(partnerId);
        Map<Key, Debt> open = new HashMap<>();
        open(side, partnerId, documentId).forEach(debt -> open.put(key(debt), debt));
        boolean refund = side == Side.CUSTOMER_CREDIT;
        List<FieldViolation> violations = new ArrayList<>();
        Map<Key, BigDecimal> used = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            Target target = balances.targetOf(line.settleDocType(), line.settleDocId());
            if (!target.posted() && !refund) {
                continue;
            }
            // Hóa đơn cũ và hóa đơn thay thế nó là cùng một khoản.
            Key key = new Key(line.settleDocType(), target.docId());
            Debt debt = open.get(key);
            BigDecimal available = debt == null
                    ? BigDecimal.ZERO
                    : debt.availableAmount()
                            .subtract(used.getOrDefault(key, BigDecimal.ZERO))
                            .max(BigDecimal.ZERO);
            used.merge(key, line.amount(), BigDecimal::add);
            if (line.amount().compareTo(available) > 0) {
                violations.add(new FieldViolation("lines[" + i + "].amount", problem(refund, debt, available)));
            }
        }
        if (!violations.isEmpty()) {
            throw refund
                    ? new BusinessException(
                            FinanceErrorCode.REFUND_EXCEEDS_CREDIT,
                            "Số tiền trả vượt số doanh nghiệp đang nợ khách hàng.",
                            violations)
                    : new BusinessException(
                            FinanceErrorCode.EXCEEDS_OPEN_AMOUNT,
                            "Có dòng vượt số còn nợ của khoản được đóng. Bớt số ở dòng đó; tiền thừa để ở phần trả trước.",
                            violations);
        }
    }

    /** Nguồn của các dòng chỉ đích danh khoản công nợ mở, theo id của khoản: phiếu chỉ giữ id nên người duyệt cần biết đó là khoản nào. */
    public Map<UUID, PartnerBalances.Source> sourcesOf(List<Line> lines) {
        return balances.sourcesOf(lines.stream()
                .filter(line -> line.settleDocType().equals(PartnerBalances.OPEN_ITEM))
                .map(Line::settleDocId)
                .toList());
    }

    private static String problem(boolean refund, @Nullable Debt debt, BigDecimal available) {
        String what = refund ? "Vượt số còn trả lại được " : "Vượt số còn đóng được ";
        return what + available.toPlainString() + " của khoản này"
                + (debt != null && debt.heldAmount().signum() > 0
                        ? " (phiếu khác đang giữ " + debt.heldAmount().toPlainString() + ")."
                        : ".");
    }

    /** Dòng nêu chứng từ chưa vào sổ: phiếu vẫn đi tiếp được, tiền nằm ở phần trả trước cho tới khi chứng từ đó vào sổ. */
    public List<String> warnings(List<Line> lines) {
        long waiting = lines.stream()
                .filter(line -> !balances.targetOf(line.settleDocType(), line.settleDocId())
                        .posted())
                .count();
        return waiting == 0
                ? List.of()
                : List.of("Có " + waiting
                        + " chứng từ được đóng chưa vào sổ công nợ. Số tiền của dòng đó là tiền trả trước"
                        + " cho tới khi chứng từ vào sổ.");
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

    private Debt debt(Side side, Item item, BigDecimal held) {
        BigDecimal available = side == Side.CUSTOMER_CREDIT && beingReversed(item.sourceDocId())
                ? BigDecimal.ZERO
                : item.openAmount().subtract(held).max(BigDecimal.ZERO);
        return new Debt(
                item.settleDocType(),
                item.settleDocId(),
                item.sourceDocType(),
                item.sourceDocId(),
                item.docNo(),
                item.docDate(),
                item.dueDate(),
                item.openAmount(),
                held,
                available);
    }

    private static Key key(Debt debt) {
        return new Key(debt.settleDocType(), debt.settleDocId());
    }

    private Map<Key, BigDecimal> heldBy(Side side, UUID partnerId, @Nullable UUID except) {
        String sql = switch (side) {
            case CUSTOMER_CREDIT, SUPPLIER_DEBT -> HELD_BY_PAYMENTS;
            case CUSTOMER_DEBT, SUPPLIER_CREDIT -> HELD_BY_RECEIPTS;
        };
        String kind = switch (side) {
            case CUSTOMER_CREDIT -> "CUSTOMER_REFUND";
            case SUPPLIER_DEBT -> "SUPPLIER";
            case CUSTOMER_DEBT -> "CUSTOMER";
            case SUPPLIER_CREDIT -> "SUPPLIER_REFUND";
        };
        Map<Key, BigDecimal> held = new HashMap<>();
        jdbc.sql(sql)
                .param("kind", kind)
                .param("partner", partnerId)
                .param("self", except)
                .query((rs, n) -> new Line(rs.getString(1), rs.getObject(2, UUID.class), rs.getBigDecimal(3)))
                .list()
                // Phiếu nêu hóa đơn đã bị thay thế thì đang giữ chỗ ở hóa đơn mới.
                .forEach(line -> held.merge(
                        new Key(
                                line.settleDocType(),
                                balances.targetOf(line.settleDocType(), line.settleDocId())
                                        .docId()),
                        line.amount(),
                        BigDecimal::add));
        return held;
    }

    private boolean beingReversed(UUID docId) {
        return jdbc.sql("select exists (select 1 from fin.receipt where reversal_of_id = :id)")
                .param("id", docId)
                .query(Boolean.class)
                .single();
    }
}
