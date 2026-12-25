package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Nội dung một sao kê cần nhập (đã qua kiểm dạng ở controller; service kiểm nghiệp vụ).
 *
 * @param fileSha256 mã băm của tệp khi sao kê đọc từ tệp, trống khi gửi qua JSON
 */
public record BankStatementImport(
        UUID cashAccountId,
        String statementNo,
        LocalDate periodFrom,
        LocalDate periodTo,
        BigDecimal openingBalance,
        BigDecimal closingBalance,
        List<Line> lines,
        @Nullable String fileSha256,
        Source source) {

    /** Sao kê đến từ đâu. */
    public enum Source {
        /** Gửi từng dòng qua JSON. */
        TYPED,
        /** Đọc từ tệp. */
        FILE,
        /** Lấy từ ngân hàng qua cổng tích hợp. */
        BANK
    }

    /** Một dòng của sao kê, theo thứ tự ngân hàng liệt kê. */
    public record Line(
            LocalDate txDate,
            BankDirection direction,
            BigDecimal amount,
            String description,
            @Nullable String bankRef) {}
}
