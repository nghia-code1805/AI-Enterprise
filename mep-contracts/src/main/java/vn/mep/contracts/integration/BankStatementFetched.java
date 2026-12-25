package vn.mep.contracts.integration;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Sao kê ngân hàng trả về, bằng VND.
 *
 * @param openingBalance số dư trước giao dịch đầu tiên
 * @param closingBalance số dư sau giao dịch cuối cùng
 * @param lines          giao dịch theo thứ tự ngân hàng liệt kê, tối đa {@value #MAX_LINES}; rỗng khi không có giao dịch nào
 */
public record BankStatementFetched(BigDecimal openingBalance, BigDecimal closingBalance, List<BankTransaction> lines) {

    /** Số giao dịch tối đa của một lần lấy; nhiều hơn thì chia khoảng ngày. */
    public static final int MAX_LINES = 2000;

    /** Chiều tiền nhìn từ doanh nghiệp. */
    public enum CashFlow {
        IN,
        OUT
    }

    /**
     * Một giao dịch.
     *
     * @param amount      số tiền, luôn dương
     * @param description nội dung, tối đa 1.000 ký tự
     * @param bankRef     số tham chiếu của ngân hàng, tối đa 100 ký tự
     */
    public record BankTransaction(
            LocalDate txDate,
            CashFlow direction,
            BigDecimal amount,
            String description,
            @Nullable String bankRef) {}
}
