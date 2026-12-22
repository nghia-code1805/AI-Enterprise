package vn.mep.accounting.internal.closing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PeriodCloseCheck;
import vn.mep.platform.kernel.DocumentStatus;

/**
 * Chặn khóa kỳ khi kỳ chưa kết chuyển xong (ADR 0042): còn chứng từ kết chuyển chưa ghi sổ có ngày trong kỳ, hoặc cuối kỳ còn số dư
 * ở tài khoản phải kết chuyển (521, doanh thu, chi phí, 911): quên kết chuyển, hoặc có bút toán ghi thêm sau lần kết chuyển (lập
 * chứng từ bổ sung).
 */
@Component
class ClosingRunCloseCheck implements PeriodCloseCheck {

    /** Số tài khoản nêu tên tối đa trong thông điệp. */
    private static final int MAX_LISTED = 5;

    private final ClosingRunRepository runs;
    private final ClosingBalanceReader balances;

    ClosingRunCloseCheck(ClosingRunRepository runs, ClosingBalanceReader balances) {
        this.runs = runs;
        this.balances = balances;
    }

    @Override
    public Optional<String> pendingWork(LocalDate from, LocalDate to) {
        List<String> pending = new ArrayList<>();
        long count = runs.countUnpostedBetween(from, to, DocumentStatus.POSTED);
        if (count > 0) {
            pending.add("còn " + count + " chứng từ kết chuyển chưa ghi sổ");
        }
        Map<String, BigDecimal> open = balances.balances(to);
        if (!open.isEmpty()) {
            List<String> accounts = open.keySet().stream().limit(MAX_LISTED).toList();
            pending.add("còn số dư chưa kết chuyển ở tài khoản " + String.join(", ", accounts)
                    + (open.size() > MAX_LISTED ? " và " + (open.size() - MAX_LISTED) + " tài khoản khác" : ""));
        }
        return pending.isEmpty() ? Optional.empty() : Optional.of(String.join("; ", pending));
    }
}
