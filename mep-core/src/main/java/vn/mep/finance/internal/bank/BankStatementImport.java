package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Nội dung một sao kê cần nhập (đã qua kiểm dạng ở controller; service kiểm nghiệp vụ). */
public record BankStatementImport(
        UUID cashAccountId,
        String statementNo,
        LocalDate periodFrom,
        LocalDate periodTo,
        BigDecimal openingBalance,
        BigDecimal closingBalance,
        List<Line> lines) {

    /** Một dòng của sao kê, theo thứ tự ngân hàng liệt kê. */
    public record Line(
            LocalDate txDate,
            BankDirection direction,
            BigDecimal amount,
            String description,
            @Nullable String bankRef) {}
}
