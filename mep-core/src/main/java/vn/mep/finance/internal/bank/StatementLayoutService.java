package vn.mep.finance.internal.bank;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.finance.internal.cash.CashScopes;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Khai mẫu tệp sao kê của từng quỹ ngân hàng. */
@Service
public class StatementLayoutService {

    static final String TOPIC = "fin.statement_layout";

    private static final String READ = "finance.cash-account:read";

    private final StatementLayoutRepository layouts;
    private final CashAccountRepository cashAccounts;
    private final CashScopes scopes;
    private final PlatformApi platform;

    StatementLayoutService(
            StatementLayoutRepository layouts,
            CashAccountRepository cashAccounts,
            CashScopes scopes,
            PlatformApi platform) {
        this.layouts = layouts;
        this.cashAccounts = cashAccounts;
        this.scopes = scopes;
        this.platform = platform;
    }

    /** Mẫu và số lần khai ({@code ETag}): 1 là lần khai đầu, 0 dành cho quỹ chưa khai. */
    public record Declared(StatementColumns columns, long revision) {}

    @PreAuthorize("hasAuthority('finance.cash-account:read')")
    @Transactional(readOnly = true)
    public Declared get(UUID cashAccountId) {
        return scopes.visible(READ, cashAccountId)
                .flatMap(cash -> layouts.findByCashAccountId(cashAccountId))
                .map(StatementLayoutService::declared)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Quỹ " + cashAccountId + " chưa khai mẫu tệp sao kê"));
    }

    /**
     * Khai hoặc thay mẫu của quỹ; chưa khai thì {@code expectedRevision} là 0.
     *
     * @throws BusinessException {@code REFERENCE_INVALID}, {@code VALIDATION}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('finance.cash-account:update')")
    @Transactional
    public Declared change(UUID cashAccountId, long expectedRevision, StatementColumns columns) {
        scopes.requireWrite("finance.cash-account:update", cashAccountId);
        // Khóa quỹ: hai người cùng khai lần đầu thì người sau thấy mẫu của người trước.
        CashAccount cash = cashAccounts
                .findForUpdate(cashAccountId)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy quỹ " + cashAccountId));
        if (cash.getKind() != CashKind.BANK) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID,
                    "Quỹ \"" + cash.getName() + "\" là quỹ tiền mặt nên không có sao kê ngân hàng");
        }
        requireValid(columns);
        StatementLayout layout = layouts.findByCashAccountId(cashAccountId).orElse(null);
        if ((layout == null ? 0 : revision(layout)) != expectedRevision) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "Mẫu tệp sao kê đã đổi; tải lại rồi thử lại.");
        }
        if (layout == null) {
            layout = new StatementLayout(cashAccountId, columns);
        } else {
            layout.change(columns);
        }
        StatementLayout saved = layouts.saveAndFlush(layout);
        platform.notifyChange(TOPIC, cashAccountId);
        return declared(saved);
    }

    private static void requireValid(StatementColumns columns) {
        List<FieldViolation> violations = new ArrayList<>();
        boolean twoColumns = columns.debit() != null && columns.credit() != null && columns.amount() == null;
        boolean oneColumn = columns.debit() == null && columns.credit() == null && columns.amount() != null;
        if (!twoColumns && !oneColumn) {
            violations.add(new FieldViolation(
                    "amountColumn", "Khai cả cột ghi nợ và cột ghi có, hoặc chỉ khai một cột số tiền có dấu."));
        }
        Set<String> seen = new HashSet<>();
        for (String header : columns.headers()) {
            if (!seen.add(StatementFileReader.normalize(header))) {
                violations.add(new FieldViolation("columns", "Tiêu đề \"" + header + "\" được khai cho hai cột."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Mẫu tệp sao kê không hợp lệ.", violations);
        }
    }

    private static Declared declared(StatementLayout layout) {
        return new Declared(layout.columns(), revision(layout));
    }

    private static long revision(StatementLayout layout) {
        Long version = layout.getVersion();
        return version == null ? 1 : version + 1;
    }
}
