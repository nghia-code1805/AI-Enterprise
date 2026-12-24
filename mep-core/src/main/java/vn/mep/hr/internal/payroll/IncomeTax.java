package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.util.List;
import vn.mep.platform.kernel.Amounts;

/** Biểu thuế lũy tiến từng phần của thuế TNCN từ tiền lương; thuần Java. */
final class IncomeTax {

    private IncomeTax() {}

    /** Một bậc: phần thu nhập tính thuế mỗi tháng từ {@code floor} trở lên (tới bậc sau) chịu {@code ratePercent} phần trăm. */
    record Bracket(BigDecimal floor, BigDecimal ratePercent) {}

    /**
     * Thuế của {@code taxable}, làm tròn về đồng một lần.
     *
     * @param brackets các bậc theo mức tăng dần
     * @param months   1 khi khấu trừ hằng tháng, 12 khi tổng hợp cả năm (mức của biểu thuế nhân theo)
     */
    static BigDecimal progressive(BigDecimal taxable, List<Bracket> brackets, int months) {
        BigDecimal factor = BigDecimal.valueOf(months);
        BigDecimal weighted = BigDecimal.ZERO;
        for (int i = 0; i < brackets.size(); i++) {
            BigDecimal floor = brackets.get(i).floor().multiply(factor);
            BigDecimal top = i + 1 < brackets.size()
                    ? taxable.min(brackets.get(i + 1).floor().multiply(factor))
                    : taxable;
            if (top.compareTo(floor) > 0) {
                weighted = weighted.add(
                        top.subtract(floor).multiply(brackets.get(i).ratePercent()));
            }
        }
        return Amounts.vndPercentOf(weighted, BigDecimal.ONE);
    }
}
