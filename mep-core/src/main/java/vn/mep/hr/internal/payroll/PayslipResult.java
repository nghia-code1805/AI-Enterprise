package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.paycomponent.PayComponentKind;

/** Kết quả tính lương một người. */
record PayslipResult(Totals totals, Days days, List<Line> lines, List<Issue> issues) {

    /** @param exempt phần không chịu thuế của khoản thu nhập, 0 với loại khác */
    record Line(
            String code,
            PayComponentKind kind,
            BigDecimal amount,
            BigDecimal exempt,
            @Nullable String accountCode,
            @Nullable UUID orgUnitId,
            @Nullable UUID productionOrderId) {}

    record Days(
            BigDecimal worked, BigDecimal paid, BigDecimal unpaid, BigDecimal overtimeHours, BigDecimal nightHours) {}

    /**
     * @param socialBase       lương đóng BHXH, BHYT, KPCĐ sau khi áp sàn và trần; 0 khi không đóng
     * @param unemploymentBase lương đóng BHTN sau khi áp trần; 0 khi không đóng
     * @param taxable          thu nhập tính thuế
     */
    record Totals(
            BigDecimal gross,
            BigDecimal exempt,
            BigDecimal socialBase,
            BigDecimal unemploymentBase,
            BigDecimal employeeInsurance,
            BigDecimal taxable,
            BigDecimal tax,
            BigDecimal advance,
            BigDecimal otherDeductions,
            BigDecimal net,
            BigDecimal employerCost) {}

    enum Severity {
        /** Chặn trình bảng lương. */
        ERROR,
        WARNING
    }

    record Issue(Severity severity, String message) {}

    boolean hasErrors() {
        return issues.stream().anyMatch(issue -> issue.severity() == Severity.ERROR);
    }

    /** Tổng tiền của các dòng mang mã này. */
    BigDecimal amountOf(String code) {
        return lines.stream()
                .filter(line -> line.code().equals(code))
                .map(Line::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
