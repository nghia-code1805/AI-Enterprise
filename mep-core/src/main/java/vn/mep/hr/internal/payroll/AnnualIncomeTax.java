package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;

/** Thuế TNCN cả năm của một cá nhân cư trú (Q-23): giảm trừ bản thân đủ 12 tháng, biểu thuế nhân 12; thuần Java. */
final class AnnualIncomeTax {

    private static final int MONTHS = 12;

    private AnnualIncomeTax() {}

    /**
     * @param taxable    thu nhập tính thuế cả năm
     * @param difference thuế cả năm trừ thuế đã khấu trừ: dương là còn phải nộp, âm là nộp thừa
     */
    record Result(
            BigDecimal selfDeduction,
            BigDecimal dependentDeduction,
            BigDecimal taxable,
            BigDecimal tax,
            BigDecimal difference) {}

    /**
     * @param income          thu nhập chịu thuế cả năm
     * @param insurance       bảo hiểm người lao động đóng
     * @param dependentMonths tổng số tháng của mọi người phụ thuộc
     */
    static Result of(
            BigDecimal income,
            BigDecimal insurance,
            long dependentMonths,
            BigDecimal withheld,
            PayrollParams.Tax params) {
        BigDecimal self = params.selfDeduction().multiply(BigDecimal.valueOf(MONTHS));
        BigDecimal dependents = params.dependentDeduction().multiply(BigDecimal.valueOf(dependentMonths));
        BigDecimal taxable =
                income.subtract(insurance).subtract(self).subtract(dependents).max(BigDecimal.ZERO);
        BigDecimal tax = IncomeTax.progressive(taxable, params.brackets(), MONTHS);
        return new Result(self, dependents, taxable, tax, tax.subtract(withheld));
    }
}
