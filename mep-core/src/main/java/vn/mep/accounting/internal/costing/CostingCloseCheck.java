package vn.mep.accounting.internal.costing;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.kernel.DocumentStatus;

/**
 * Chặn khóa kỳ khi giá thành của kỳ chưa xong (thiết kế GĐ 3 mục 9.7): còn chứng từ giá thành chưa ghi sổ, cuối kỳ còn số dư 621, 622,
 * 627, hoặc kỳ có nhập sản phẩm mà chưa chốt (khóa rồi thì không ghi được bút toán giá thành của kỳ, và tháng sau cũng không chốt được).
 */
@Component
class CostingCloseCheck implements PeriodCloseCheck {

    /** Số tài khoản nêu tên tối đa trong thông điệp. */
    private static final int MAX_LISTED = 5;

    private final CostingRunRepository runs;
    private final CostingLedgerReader ledger;
    private final CostingMonths months;

    CostingCloseCheck(CostingRunRepository runs, CostingLedgerReader ledger, CostingMonths months) {
        this.runs = runs;
        this.ledger = ledger;
        this.months = months;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        List<String> pending = new ArrayList<>();
        long count = runs.countUnpostedBetween(from, to, DocumentStatus.POSTED);
        if (count > 0) {
            pending.add("còn " + count + " chứng từ giá thành chưa ghi sổ");
        }
        List<String> open = ledger.costs(to).stream()
                .map(Costing.LedgerCost::accountCode)
                .distinct()
                .toList();
        if (!open.isEmpty()) {
            pending.add("còn chi phí sản xuất chưa tính giá thành ở tài khoản "
                    + String.join(", ", open.stream().limit(MAX_LISTED).toList())
                    + (open.size() > MAX_LISTED ? " và " + (open.size() - MAX_LISTED) + " tài khoản khác" : ""));
        } else if (runs.lastPostedBefore(to.plusDays(1), DocumentStatus.POSTED)
                        .filter(closed -> !closed.isBefore(to))
                        .isEmpty()
                && months.needsCosting(YearMonth.from(to))) {
            pending.add("có sản phẩm nhập kho nhưng chưa chốt giá thành");
        }
        return pending.isEmpty() ? Optional.empty() : Optional.of(String.join("; ", pending));
    }
}
