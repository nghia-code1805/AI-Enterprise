package vn.mep.accounting.internal.tax;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;

/**
 * Lỗ tính thuế hệ thống biết và phần đã chuyển (ADR 0071). Chứng từ tính lũy kế nên mỗi năm chỉ nhìn chứng từ còn hiệu lực ghi sổ sau cùng: lỗ của một
 * năm lấy từ chứng từ năm ra thu nhập âm, phần đã chuyển lấy từ dòng lỗ trên chứng từ của các năm sau.
 */
@Component
class TaxLosses {

    private final IncomeTaxRunRepository runs;
    private final PlatformApi platform;

    TaxLosses(IncomeTaxRunRepository runs, PlatformApi platform) {
        this.runs = runs;
        this.platform = platform;
    }

    /** Số năm được chuyển lỗ, áp dụng ở ngày {@code on}. */
    int carryYears(LocalDate on) {
        return platform.legalParam("cit.loss_carry.years", null, on).value().intValueExact();
    }

    /** Lỗ của các năm từ {@code fromYear} tới {@code toYear}, và phần đã chuyển vào các năm sau đó tới hết {@code usedUntil}. */
    @Transactional(propagation = Propagation.MANDATORY)
    Map<Integer, Loss> known(int fromYear, int toYear, int usedUntil) {
        Map<Integer, IncomeTaxRun> last = new TreeMap<>();
        runs.findEffective(fromYear, usedUntil).forEach(run -> last.put(run.getFiscalYear(), run));
        Map<Integer, Loss> losses = new TreeMap<>();
        last.forEach((year, run) -> {
            if (year <= toYear
                    && run.getQuarter() == null
                    && run.getIncomeBeforeLoss().signum() < 0) {
                BigDecimal used = last.values().stream()
                        .filter(later -> later.getFiscalYear() > year)
                        .map(later -> lossOf(later.itemContents(), year))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                losses.put(year, new Loss(run.getIncomeBeforeLoss().negate(), used));
            }
        });
        return losses;
    }

    /** Lỗ nhập trên chứng từ {@code run} mà vượt số hệ thống biết còn lại: chỉ cảnh báo, vì năm đó có thể chưa dùng hệ thống. */
    @Transactional(propagation = Propagation.MANDATORY)
    List<String> warnings(IncomeTaxRun run) {
        int year = run.getFiscalYear();
        List<IncomeTax.Item> entered = run.itemContents().stream()
                .filter(item -> item.kind() == IncomeTaxItemKind.LOSS)
                .toList();
        if (entered.isEmpty()) {
            return List.of();
        }
        Map<Integer, Loss> known = known(year - carryYears(run.getDocDate()), year - 1, year - 1);
        List<String> warnings = new ArrayList<>();
        for (IncomeTax.Item item : entered) {
            Loss loss = item.lossYear() == null ? null : known.get(item.lossYear());
            if (loss == null) {
                warnings.add("Hệ thống không có số lỗ của năm " + item.lossYear()
                        + "; đối chiếu với tờ khai quyết toán năm đó.");
            } else if (item.amount().compareTo(loss.remaining()) > 0) {
                warnings.add("Lỗ năm " + item.lossYear() + " nhập vượt số còn được chuyển mà hệ thống biết "
                        + item.amount().subtract(loss.remaining()).toPlainString() + " đồng.");
            }
        }
        return warnings;
    }

    private static BigDecimal lossOf(List<IncomeTax.Item> items, int year) {
        return items.stream()
                .filter(item ->
                        item.kind() == IncomeTaxItemKind.LOSS && item.lossYear() != null && item.lossYear() == year)
                .map(IncomeTax.Item::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Lỗ của một năm và phần đã chuyển vào các năm sau. */
    record Loss(BigDecimal amount, BigDecimal used) {

        BigDecimal remaining() {
            return amount.subtract(used).max(BigDecimal.ZERO);
        }
    }
}
