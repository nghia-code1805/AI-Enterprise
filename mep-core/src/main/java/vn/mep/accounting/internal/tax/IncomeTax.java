package vn.mep.accounting.internal.tax;

import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;

/**
 * Phép tính thuế thu nhập doanh nghiệp lũy kế từ đầu năm (ADR 0071, thiết kế lát 5 mục 5.1). Thuần Java, không đọc dữ liệu; đối chiếu số tính tay ở
 * {@code docs/phases/bo-sung/data/README.md} tình huống 34–37: đỏ thì xem lại phép tính, không sửa số.
 */
final class IncomeTax {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private IncomeTax() {}

    /** Một dòng nhập tay; số tiền dương, lũy kế từ đầu năm. {@code lossYear} chỉ có ở {@link IncomeTaxItemKind#LOSS}. */
    record Item(
            IncomeTaxItemKind kind,
            @Nullable Integer lossYear,
            @Nullable String description,
            BigDecimal amount) {}

    /** Phần kế toán nhập. {@code priorProfit} và {@code bookedOutside} có dấu, 0 khi không có. */
    record Inputs(
            List<Item> items,
            BigDecimal priorProfit,
            @Nullable String priorProfitReason,
            BigDecimal taxRate,
            @Nullable String rateReason,
            BigDecimal reductionPercent,
            @Nullable String reductionReason,
            BigDecimal bookedOutside,
            @Nullable String bookedOutsideReason) {

        Inputs {
            items = List.copyOf(items);
        }
    }

    /**
     * Phần hệ thống lấy từ sổ cái và các chứng từ thuế trước.
     *
     * @param profit          lợi nhuận trước thuế từ 01/01 tới ngày chứng từ
     * @param bookedTax       tổng số các chứng từ thuế trong năm đã ghi sổ
     * @param outsideExpense  phát sinh 82111 trong năm không thuộc chứng từ thuế nào, Nợ trừ Có
     * @param previousRevenue doanh thu năm trước, {@code null} khi sổ không đủ năm
     * @param suggestedRate   thuế suất gợi ý, {@code null} khi không gợi ý được
     */
    record Ledger(
            BigDecimal profit,
            BigDecimal bookedTax,
            BigDecimal outsideExpense,
            @Nullable BigDecimal previousRevenue,
            @Nullable BigDecimal suggestedRate) {}

    record Result(
            BigDecimal incomeBeforeLoss,
            BigDecimal lossUsed,
            BigDecimal taxableIncome,
            BigDecimal cumulativeTax,
            BigDecimal amount) {}

    /** Thuế suất và ngưỡng doanh thu năm trước, từ tham số pháp lý. */
    record Rates(
            BigDecimal micro, BigDecimal microRevenue, BigDecimal small, BigDecimal smallRevenue, BigDecimal standard) {

        BigDecimal suggest(BigDecimal previousRevenue) {
            if (previousRevenue.compareTo(microRevenue) <= 0) {
                return micro;
            }
            return previousRevenue.compareTo(smallRevenue) <= 0 ? small : standard;
        }
    }

    static BigDecimal incomeBeforeLoss(Inputs inputs, Ledger ledger) {
        return ledger.profit()
                .add(inputs.priorProfit())
                .add(total(inputs.items(), IncomeTaxItemKind.INCREASE))
                .subtract(total(inputs.items(), IncomeTaxItemKind.DECREASE))
                .subtract(total(inputs.items(), IncomeTaxItemKind.EXEMPT));
    }

    /** Lỗ được chuyển nhiều nhất: thu nhập trước khi trừ lỗ, lỗ thì 0. */
    static BigDecimal maxLoss(Inputs inputs, Ledger ledger) {
        return incomeBeforeLoss(inputs, ledger).max(BigDecimal.ZERO);
    }

    /** Người gọi đã kiểm lỗ được chuyển không vượt {@link #maxLoss}. Làm tròn một lần ở cuối. */
    static Result compute(Inputs inputs, Ledger ledger) {
        BigDecimal income = incomeBeforeLoss(inputs, ledger);
        BigDecimal loss = total(inputs.items(), IncomeTaxItemKind.LOSS);
        BigDecimal taxable = income.max(BigDecimal.ZERO).subtract(loss);
        BigDecimal effectiveRate = inputs.taxRate()
                .multiply(ONE_HUNDRED.subtract(inputs.reductionPercent()))
                .movePointLeft(2);
        BigDecimal tax = Amounts.vndPercentOf(taxable, effectiveRate);
        return new Result(
                income, loss, taxable, tax, tax.subtract(ledger.bookedTax()).subtract(inputs.bookedOutside()));
    }

    static BigDecimal total(List<Item> items, IncomeTaxItemKind kind) {
        return items.stream()
                .filter(item -> item.kind() == kind)
                .map(Item::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
