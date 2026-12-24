package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import vn.mep.hr.internal.calendar.WageRegionCode;

/**
 * Tham số pháp lý của một bảng lương; tỷ lệ là phần trăm (8 = 8%). Bảo hiểm và làm thêm tra theo ngày cuối tháng lương, thuế tra theo ngày trả (ADR 0058).
 */
record PayrollParams(Insurance insurance, Overtime overtime, Tax tax) {

    /**
     * @param noContributionDays số ngày làm việc không hưởng lương trong tháng từ đó trở lên thì không đóng
     * @param minimumWages       lương tối thiểu tháng theo vùng
     */
    record Insurance(
            BigDecimal pensionEmployee,
            BigDecimal pensionEmployer,
            BigDecimal sicknessEmployer,
            BigDecimal accidentEmployer,
            BigDecimal healthEmployee,
            BigDecimal healthEmployer,
            BigDecimal unemploymentEmployee,
            BigDecimal unemploymentEmployer,
            BigDecimal unionFee,
            BigDecimal referenceLevel,
            BigDecimal wageCapMultiple,
            BigDecimal unemploymentCapMultiple,
            BigDecimal noContributionDays,
            Map<WageRegionCode, BigDecimal> minimumWages) {}

    /** Tỷ lệ so với đơn giá giờ của ngày thường, và giới hạn giờ làm thêm. */
    record Overtime(
            BigDecimal weekday,
            BigDecimal restDay,
            BigDecimal holiday,
            BigDecimal nightAllowance,
            BigDecimal nightOvertimeExtra,
            BigDecimal monthLimit,
            BigDecimal yearLimit) {}

    /** @param exemptions mức miễn thuế theo khóa tham số mà các khoản lương dùng */
    record Tax(
            BigDecimal selfDeduction,
            BigDecimal dependentDeduction,
            List<IncomeTax.Bracket> brackets,
            BigDecimal flatRate,
            BigDecimal flatThreshold,
            BigDecimal nonResidentRate,
            Map<String, BigDecimal> exemptions) {}
}
