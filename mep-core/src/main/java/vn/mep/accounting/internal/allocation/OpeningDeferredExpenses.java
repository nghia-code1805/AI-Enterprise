package vn.mep.accounting.internal.allocation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;

/**
 * Đường thứ ba tạo thẻ chi phí chờ phân bổ, ngoài chứng từ ghi nhận: thẻ của chứng từ số dư đầu kỳ (ADR 0045), tạo khi chứng từ
 * đó được duyệt đủ cấp. Thẻ mang số còn lại của hệ thống cũ làm tổng số cần phân bổ, số kỳ còn lại và phân bổ từ tháng chuyển
 * đổi. Không kiểm quyền: người gọi (duyệt số dư đầu kỳ) đã kiểm.
 */
@Component
public class OpeningDeferredExpenses {

    private final DeferredExpenseRepository cards;
    private final PlatformApi platform;

    OpeningDeferredExpenses(DeferredExpenseRepository cards, PlatformApi platform) {
        this.cards = cards;
        this.platform = platform;
    }

    /** Một thẻ đầu kỳ: số còn lại chưa phân bổ và số tháng còn lại. */
    public record OpeningDeferredExpense(
            String code,
            String name,
            UUID orgUnitId,
            String deferredAccount,
            String expenseAccount,
            BigDecimal remainingAmount,
            int remainingPeriods) {

        public OpeningDeferredExpense {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(deferredAccount, "deferredAccount");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(remainingAmount, "remainingAmount");
        }
    }

    /** Đã có thẻ mã {@code code} (không phân biệt hoa thường). */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean codeTaken(String code) {
        return cards.existsByCodeIgnoreCase(code);
    }

    /** Tạo các thẻ đầu kỳ, phân bổ từ tháng của {@code conversionDate}; trả id theo thứ tự. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> create(LocalDate conversionDate, List<OpeningDeferredExpense> expenses) {
        List<UUID> ids = new ArrayList<>(expenses.size());
        for (OpeningDeferredExpense expense : expenses) {
            DeferredExpense card = cards.save(new DeferredExpense(new DeferredExpense.Content(
                    expense.code(),
                    expense.name(),
                    expense.orgUnitId(),
                    expense.deferredAccount(),
                    expense.expenseAccount(),
                    expense.remainingAmount(),
                    BigDecimal.ZERO,
                    expense.remainingPeriods(),
                    conversionDate,
                    null,
                    null)));
            ids.add(card.requireId());
            platform.notifyChange(DeferredExpenseService.TOPIC, card.requireId());
        }
        cards.flush();
        return ids;
    }
}
