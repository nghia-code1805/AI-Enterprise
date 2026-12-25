package vn.mep.hr;

import java.math.BigDecimal;

/**
 * Số còn phải trả theo sổ của {@code hr} ở cuối một ngày; âm là đã trả trước (tạm ứng chưa trừ).
 *
 * @param wages         còn phải trả người lao động
 * @param contributions còn phải nộp
 */
public record PayrollBalances(BigDecimal wages, ContributionAmounts contributions) {}
