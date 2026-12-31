package vn.mep.accounting.internal.openitem;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.domain.Page;

/**
 * Công nợ còn mở gom theo đối tác, chia theo tuổi nợ tính tới {@code asOf} (thiết kế giao diện C3, LO-54, TK-296).
 *
 * @param totals tổng của mọi đối tác khớp bộ lọc, không chỉ của trang này
 */
public record PartnerDebtSummary(LocalDate asOf, Amounts totals, Page<Row> partners) {

    /** Một đối tác. */
    public record Row(UUID partnerId, Amounts amounts) {}

    /**
     * Số của một đối tác hoặc của tất cả. {@code total} là tổng các cột nợ; {@code prepaid} là tiền trả trước hoặc trả thừa, <b>không</b> trừ
     * vào nợ, vì trừ đi thì che mất khoản quá hạn.
     *
     * @param noDueDate khoản nợ không khai hạn thanh toán
     */
    public record Amounts(
            BigDecimal total,
            BigDecimal notDue,
            BigDecimal overdue1To30,
            BigDecimal overdue31To60,
            BigDecimal overdue61To90,
            BigDecimal overdueOver90,
            BigDecimal noDueDate,
            BigDecimal prepaid) {

        static final Amounts ZERO = new Amounts(
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO);

        /** Tổng phần đã quá hạn. */
        public BigDecimal overdue() {
            return overdue1To30.add(overdue31To60).add(overdue61To90).add(overdueOver90);
        }

        Amounts plus(Amounts other) {
            return new Amounts(
                    total.add(other.total),
                    notDue.add(other.notDue),
                    overdue1To30.add(other.overdue1To30),
                    overdue31To60.add(other.overdue31To60),
                    overdue61To90.add(other.overdue61To90),
                    overdueOver90.add(other.overdueOver90),
                    noDueDate.add(other.noDueDate),
                    prepaid.add(other.prepaid));
        }
    }
}
