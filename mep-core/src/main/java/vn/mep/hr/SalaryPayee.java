package vn.mep.hr;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * Một người nhận tiền chuyển khoản, để lập tệp cho ngân hàng. Mang tiền lương và số tài khoản của từng người: bên gọi chỉ dùng trong bộ nhớ, không
 * lưu và không ghi log, nên {@link #toString()} không in nội dung.
 */
public record SalaryPayee(
        @Nullable String bankName,
        @Nullable String accountNo,
        @Nullable String accountHolder,
        BigDecimal amount) {

    @Override
    public String toString() {
        return "SalaryPayee[***]";
    }
}
