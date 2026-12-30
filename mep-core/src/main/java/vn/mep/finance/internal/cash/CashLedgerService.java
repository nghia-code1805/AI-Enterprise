package vn.mep.finance.internal.cash;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.CashLedger;
import vn.mep.finance.CashLedger.Entry;
import vn.mep.finance.CashLedger.Totals;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CursorPage;
import vn.mep.platform.kernel.CursorQuery;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Số dư và sổ của quỹ, tính từ sổ cái lúc xem. Sổ cái ghi theo số hiệu tài khoản: hai quỹ khai chung một số hiệu thì số dư là của cả hai, nên
 * phải nói rõ; quỹ kia ngoài phạm vi người xem thì không cho xem số.
 */
@Service
public class CashLedgerService {

    private static final String READ = "finance.cash-account:read";

    /** Khoảng xem dài nhất của sổ quỹ. */
    private static final int MAX_MONTHS = 12;

    private final CashAccountRepository accounts;
    private final CashLedger ledger;
    private final DataScopes scopes;
    private final Clock clock;

    CashLedgerService(CashAccountRepository accounts, CashLedger ledger, DataScopes scopes, Clock clock) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.scopes = scopes;
        this.clock = clock;
    }

    /**
     * @param balance    số dư tới hết ngày hỏi; {@code null} khi quỹ dùng chung số hiệu với quỹ ngoài phạm vi người xem
     * @param sharedWith mã các quỹ khác cùng số hiệu mà người xem thấy được
     */
    public record Balance(UUID cashAccountId, @Nullable BigDecimal balance, List<String> sharedWith) {}

    public record Book(Totals totals, List<String> sharedWith, CursorPage<Entry> entries) {}

    private record Sharing(List<String> visible, boolean beyondScope) {}

    /** Số dư của mọi quỹ người xem thấy được, tới hết ngày {@code on} (trống là hôm nay). */
    @PreAuthorize("hasAuthority('finance.cash-account:read')")
    @Transactional(readOnly = true)
    public List<Balance> balances(@Nullable LocalDate on) {
        DataScope scope = scopes.of(READ);
        List<CashAccount> all = accounts.findAll(Sort.by("code"));
        List<CashAccount> visible = all.stream()
                .filter(account -> scope.contains(account.getOrgUnitId()))
                .toList();
        Map<String, BigDecimal> balances = ledger.balances(
                visible.stream().map(CashAccount::getLedgerAccountCode).collect(Collectors.toSet()),
                on == null ? LocalDate.now(clock) : on);
        return visible.stream()
                .map(account -> {
                    Sharing sharing = sharing(account, all, scope);
                    return new Balance(
                            account.requireId(),
                            sharing.beyondScope()
                                    ? null
                                    : balances.getOrDefault(account.getLedgerAccountCode(), BigDecimal.ZERO),
                            sharing.visible());
                })
                .toList();
    }

    /**
     * Sổ của một quỹ trong khoảng ngày: số dư đầu, từng khoản thu chi kèm số dư sau nó, số dư cuối.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code INVALID_PARAMETER}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('finance.cash-account:read')")
    @Transactional(readOnly = true)
    public Book book(UUID cashAccountId, LocalDate from, LocalDate to, CursorQuery page) {
        DataScope scope = scopes.of(READ);
        CashAccount account = accounts.findById(cashAccountId)
                .filter(found -> scope.contains(found.getOrgUnitId()))
                .orElseThrow(() -> CashAccountService.notFound(cashAccountId));
        if (to.isBefore(from) || !to.isBefore(from.plusMonths(MAX_MONTHS))) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation(
                            "to", "Đến ngày không trước từ ngày và khoảng xem tối đa " + MAX_MONTHS + " tháng.")));
        }
        Sharing sharing = sharing(account, accounts.findAll(Sort.by("code")), scope);
        if (sharing.beyondScope()) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN,
                    "Quỹ này dùng chung tài khoản " + account.getLedgerAccountCode()
                            + " với quỹ của đơn vị khác nên không tách được sổ riêng. Kế toán mở tài khoản chi tiết cho từng quỹ.");
        }
        Totals totals = ledger.totals(account.getLedgerAccountCode(), from, to);
        List<Entry> entries = ledger.entries(
                account.getLedgerAccountCode(),
                from,
                to,
                totals.opening(),
                page.after(),
                page.limitPlusOne().max());
        return new Book(totals, sharing.visible(), CursorPage.of(entries, page.size(), Entry::id));
    }

    private static Sharing sharing(CashAccount account, List<CashAccount> all, DataScope scope) {
        List<CashAccount> others = all.stream()
                .filter(other -> !other.requireId().equals(account.requireId())
                        && other.getLedgerAccountCode().equals(account.getLedgerAccountCode()))
                .toList();
        return new Sharing(
                others.stream()
                        .filter(other -> scope.contains(other.getOrgUnitId()))
                        .map(CashAccount::getCode)
                        .toList(),
                others.stream().anyMatch(other -> !scope.contains(other.getOrgUnitId())));
    }
}
