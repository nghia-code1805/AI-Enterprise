package vn.mep.accounting.internal.reconciliation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Kết quả đối chiếu số phải trả lương, bảo hiểm, thuế TNCN với sổ cái ở cuối ngày {@code date}, trên cả doanh nghiệp.
 *
 * @param matched       mọi tài khoản khớp
 * @param waitingEvents sự kiện lương, chi lương bộ hạch toán chưa nhận (mọi ngày)
 * @param errorEvents   sự kiện nằm ở hàng đợi lỗi hạch toán
 * @param ignoredEvents sự kiện kế toán đã bỏ qua
 */
public record PayrollReconciliation(
        LocalDate date,
        boolean matched,
        long waitingEvents,
        long errorEvents,
        long ignoredEvents,
        List<PayrollReconciliationAccount> accounts) {

    /**
     * Một tài khoản; mọi số là số dư Có.
     *
     * @param payrollBalance số còn phải trả theo bảng lương và phiếu chi
     * @param openingBalance phần của bút toán số dư đầu kỳ: khoản nợ trước khi dùng MEP, không có bảng lương nào ở đây
     * @param ledgerBalance  số dư sổ cái, gồm cả số đầu kỳ
     * @param difference     sổ cái trừ đầu kỳ trừ số theo bảng lương; phiếu kế toán ghi tay vào tài khoản hiện ra ở đây
     */
    public record PayrollReconciliationAccount(
            String accountCode,
            BigDecimal payrollBalance,
            BigDecimal openingBalance,
            BigDecimal ledgerBalance,
            BigDecimal difference) {}
}
