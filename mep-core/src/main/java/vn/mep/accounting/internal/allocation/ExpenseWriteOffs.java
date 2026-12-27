package vn.mep.accounting.internal.allocation;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.DocumentStatus;

/** Phần thẻ chi phí chờ phân bổ của chứng từ ghi giảm ({@code internal.disposal}, ADR 0070); gọi trong transaction của chứng từ. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class ExpenseWriteOffs {

    private final DeferredExpenseRepository cards;
    private final AllocationRunRepository runs;
    private final PlatformApi platform;

    ExpenseWriteOffs(DeferredExpenseRepository cards, AllocationRunRepository runs, PlatformApi platform) {
        this.cards = cards;
        this.runs = runs;
        this.platform = platform;
    }

    public List<DeferredExpense> cards(Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : cards.findAllById(ids);
    }

    /** Như {@link #cards} và khóa dòng, theo id. */
    public List<DeferredExpense> cardsForUpdate(Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : cards.findAllForUpdate(ids);
    }

    /** Thẻ có phân bổ đang hiệu lực của tháng sau {@code month}. */
    public Set<UUID> allocatedAfter(Collection<UUID> ids, YearMonth month) {
        return ids.isEmpty()
                ? Set.of()
                : new HashSet<>(runs.findAllocatedAfter(
                        ids, month.getYear() * 12 + month.getMonthValue(), DocumentStatus.POSTED));
    }

    /** Tháng đã chạy phân bổ mà thẻ sẽ bị thiếu nếu phân bổ tiếp. */
    public Optional<YearMonth> runWithoutCard(DeferredExpense card) {
        return runs.latestEffectiveMonth(DocumentStatus.POSTED)
                .map(index -> YearMonth.of((index - 1) / 12, (index - 1) % 12 + 1))
                .filter(month -> card.allocationFor(month).signum() > 0);
    }

    public void end(DeferredExpense card, LocalDate on, UUID disposalId) {
        card.end(on, disposalId);
        saved(card);
    }

    public void restore(DeferredExpense card, UUID disposalId) {
        card.restore(disposalId);
        saved(card);
    }

    private void saved(DeferredExpense card) {
        cards.saveAndFlush(card);
        platform.notifyChange(DeferredExpenseService.TOPIC, card.requireId());
    }
}
