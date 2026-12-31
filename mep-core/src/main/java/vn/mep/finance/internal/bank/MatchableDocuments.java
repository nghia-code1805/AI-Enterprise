package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Phiếu thu, phiếu chi, lệnh chuyển tiền nhìn từ phía sao kê, và luật duy nhất cho biết một phiếu khớp được một dòng hay không: khớp tay, gợi ý và tự khớp
 * đều hỏi {@link Document#problem}. Đọc để khớp thì gọi dưới
 * khóa {@link vn.mep.finance.internal.FinanceLocks#BANK_SETTLEMENT}; phiếu đã duyệt không đổi số tiền nên không khóa dòng phiếu.
 */
@Component
class MatchableDocuments {

    /** Số phiếu chi lương đọc để gợi ý; mỗi tháng chỉ có vài phiếu. */
    private static final int SUGGESTION_SCAN = 200;

    private final JdbcClient jdbc;

    MatchableDocuments(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param shared  nhiều dòng sao kê cùng khớp được phiếu này (ngân hàng ghi nợ từng nhân viên)
     * @param matched tổng số tiền các dòng đã khớp với phiếu
     * @param settledElsewhere phiếu chi nằm trong lệnh đã khớp, hoặc lệnh có phiếu đã khớp riêng
     * @param orderId  lệnh chuyển tiền còn hiệu lực chứa phiếu chi này
     * @param originalNo số phiếu gốc khi đây là phiếu đảo; ngân hàng trả tiền hay chép lại nội dung cũ
     * @param reversed phiếu đã có phiếu đảo
     */
    record Document(
            BankMatchDocType type,
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID cashAccountId,
            BigDecimal amount,
            String status,
            String description,
            @Nullable String bankRef,
            boolean shared,
            BigDecimal matched,
            boolean settledElsewhere,
            @Nullable UUID orderId,
            @Nullable String orderCode,
            @Nullable String originalNo,
            boolean reversed) {

        /** Một trong các số chứng từ {@code numbers} là của phiếu này, hoặc của phiếu gốc mà nó đảo. */
        boolean isNamedIn(Collection<String> numbers) {
            return (docNo != null && numbers.contains(docNo)) || (originalNo != null && numbers.contains(originalNo));
        }

        BigDecimal remaining() {
            return amount.subtract(matched);
        }

        /** Lý do phiếu không khớp được một dòng {@code lineAmount} của quỹ {@code cash}; {@code null} là khớp được. */
        @Nullable
        AutoMatchReason problem(UUID cash, BigDecimal lineAmount) {
            if (!cashAccountId.equals(cash)) {
                return AutoMatchReason.OTHER_CASH_ACCOUNT;
            }
            if (!"APPROVED".equals(status) && !"POSTED".equals(status)) {
                return AutoMatchReason.NOT_APPROVED;
            }
            if (settledElsewhere || (shared ? remaining().signum() == 0 : matched.signum() > 0)) {
                return AutoMatchReason.ALREADY_MATCHED;
            }
            boolean fits = shared ? lineAmount.compareTo(remaining()) <= 0 : lineAmount.compareTo(amount) == 0;
            return fits ? null : AutoMatchReason.AMOUNT_DIFFERS;
        }
    }

    /** Phiếu theo id. */
    Optional<Document> find(BankMatchDocType type, UUID id) {
        return jdbc.sql(select(type) + " where d.id = :id")
                .param("type", type.name())
                .param("id", id)
                .query((rs, row) -> document(type, rs))
                .optional();
    }

    /** Số của các phiếu theo id. */
    Map<UUID, String> numbers(BankMatchDocType type, Collection<UUID> ids) {
        Map<UUID, String> numbers = new HashMap<>();
        if (!ids.isEmpty()) {
            jdbc.sql("select d.id, d.doc_no from (" + type.source() + ") d where d.id in (:ids)")
                    .param("ids", ids)
                    .query(rs -> {
                        numbers.put(rs.getObject("id", UUID.class), rs.getString("doc_no"));
                    });
        }
        return numbers;
    }

    /** Phiếu có số trong {@code docNos}, hoặc đảo phiếu có số trong đó, ở mọi quỹ và trạng thái. */
    List<Document> byNumbers(BankMatchDocType type, Collection<String> docNos) {
        if (docNos.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(select(type) + " where d.doc_no in (:numbers) or d.original_no in (:numbers)")
                .param("type", type.name())
                .param("numbers", docNos)
                .query((rs, row) -> document(type, rs))
                .list();
    }

    /** Phiếu thu của quỹ {@code cash} mang một trong các số tham chiếu ngân hàng {@code refs} (không phân biệt hoa thường). */
    List<Document> byBankRefs(UUID cash, Collection<String> refs) {
        if (refs.isEmpty()) {
            return List.of();
        }
        BankMatchDocType type = BankMatchDocType.RECEIPT;
        return jdbc.sql(select(type) + " where d.cash_account_id = :cash and lower(d.bank_ref) in (:refs)")
                .param("type", type.name())
                .param("cash", cash)
                .param(
                        "refs",
                        refs.stream().map(ref -> ref.toLowerCase(Locale.ROOT)).toList())
                .query((rs, row) -> document(type, rs))
                .list();
    }

    /** Phiếu có thể ứng với dòng {@code amount} ngày {@code txDate}, ngày chứng từ gần nhất đứng trước. */
    List<Document> candidates(BankMatchDocType type, UUID cash, BigDecimal amount, LocalDate txDate) {
        return jdbc
                .sql(select(type) + " where d.cash_account_id = :cash and d.status in ('APPROVED', 'POSTED')"
                        + " and (d.amount = :amount or (d.shared and d.amount > :amount))"
                        + " order by abs(d.doc_date - cast(:txDate as date)), d.doc_date, d.id limit "
                        + SUGGESTION_SCAN)
                .param("type", type.name())
                .param("cash", cash)
                .param("amount", amount)
                .param("txDate", txDate)
                .query((rs, row) -> document(type, rs))
                .list()
                .stream()
                .filter(document -> document.problem(cash, amount) == null)
                .toList();
    }

    private static String select(BankMatchDocType type) {
        return "select d.*, coalesce((select sum(l.amount) from fin.bank_statement_line l where l.matched_doc_type = :type"
                + " and l.matched_doc_id = d.id), 0) as matched from (" + type.source() + ") d";
    }

    private static Document document(BankMatchDocType type, ResultSet rs) throws SQLException {
        return new Document(
                type,
                rs.getObject("id", UUID.class),
                rs.getString("doc_no"),
                rs.getObject("doc_date", LocalDate.class),
                rs.getObject("cash_account_id", UUID.class),
                rs.getBigDecimal("amount"),
                Objects.requireNonNull(rs.getString("status")),
                Objects.requireNonNull(rs.getString("description")),
                rs.getString("bank_ref"),
                rs.getBoolean("shared"),
                rs.getBigDecimal("matched"),
                rs.getBoolean("settled_elsewhere"),
                rs.getObject("order_id", UUID.class),
                rs.getString("order_code"),
                rs.getString("original_no"),
                rs.getBoolean("reversed"));
    }
}
