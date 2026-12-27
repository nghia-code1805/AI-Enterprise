package vn.mep.accounting.internal.tax;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Bảng theo dõi thuế thu nhập doanh nghiệp một năm (ADR 0071, TX-5). */
public record IncomeTaxSummary(
        int year,
        List<IncomeTaxSummaryPeriod> periods,
        @Nullable IncomeTaxProvisionalCheck provisional,
        List<IncomeTaxSummaryLoss> losses) {

    /**
     * Một kỳ: quý 1–4, rồi chứng từ năm ({@code quarter} trống).
     *
     * @param bookedTax    số các chứng từ của kỳ đã ghi
     * @param paidTax      số đã nộp cho kỳ bằng phiếu chi
     * @param remainingTax số còn phải nộp tính từ đầu năm tới hết kỳ này; âm là nộp thừa
     */
    public record IncomeTaxSummaryPeriod(
            @Nullable Integer quarter, BigDecimal bookedTax, BigDecimal paidTax, BigDecimal remainingTax) {}

    /**
     * Mức tạm nộp tối thiểu của bốn quý; trống khi năm chưa có chứng từ năm.
     *
     * @param annualTax    thuế cả năm theo chứng từ năm
     * @param requiredTax  số phải nộp tối thiểu tới hết {@code deadline}
     * @param paidTax      số đã nộp cho bốn quý tới hết {@code deadline}
     * @param shortfall    số thiếu, 0 khi đủ
     */
    public record IncomeTaxProvisionalCheck(
            BigDecimal minimumPercent,
            LocalDate deadline,
            BigDecimal annualTax,
            BigDecimal requiredTax,
            BigDecimal paidTax,
            BigDecimal shortfall) {}

    /** Lỗ của một năm hệ thống biết; {@code lastYear} là năm cuối được chuyển. */
    public record IncomeTaxSummaryLoss(
            int year, BigDecimal loss, BigDecimal used, BigDecimal remaining, int lastYear) {}
}
