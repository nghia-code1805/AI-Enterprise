package vn.mep.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Cổng đọc số tiền của quỹ từ sổ cái (đảo phụ thuộc, như ADR 0047): {@code finance} khai, {@code accounting} cài. Người gọi đã kiểm người xem
 * được quỹ mang số hiệu đó. Gọi trong transaction của người gọi. Đúng một bean.
 */
public interface CashLedger {

    /** Số dư (Nợ trừ Có) tới hết ngày {@code on} của từng số hiệu; số hiệu chưa có bút toán thì không có trong kết quả. */
    Map<String, BigDecimal> balances(Collection<String> accountCodes, LocalDate on);

    /** Đầu kỳ, thu, chi, cuối kỳ của một số hiệu. */
    Totals totals(String accountCode, LocalDate from, LocalDate to);

    /** Tối đa {@code limit} dòng sau dòng {@code after}, theo ngày hạch toán. {@code opening} là số dư đầu kỳ, để tính số dư từng dòng. */
    List<Entry> entries(
            String accountCode, LocalDate from, LocalDate to, BigDecimal opening, @Nullable UUID after, int limit);

    record Totals(BigDecimal opening, BigDecimal received, BigDecimal paid, BigDecimal closing) {}

    /** @param balance số dư sau dòng này */
    record Entry(
            UUID id,
            LocalDate entryDate,
            String docType,
            UUID docId,
            @Nullable String docNo,
            String description,
            BigDecimal received,
            BigDecimal paid,
            BigDecimal balance) {}
}
