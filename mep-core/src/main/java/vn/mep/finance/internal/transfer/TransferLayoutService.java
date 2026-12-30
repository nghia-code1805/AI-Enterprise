package vn.mep.finance.internal.transfer;

import java.util.ArrayList;
import java.util.EnumSet;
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

/** Khai mẫu tệp chuyển tiền của từng quỹ ngân hàng. */
@Service
public class TransferLayoutService {

    static final String TOPIC = "fin.transfer_layout";

    /** Thiếu một trong các trường này thì ngân hàng không trả được, hoặc sao kê về không tự khớp được. */
    private static final Set<TransferField> REQUIRED = EnumSet.of(
            TransferField.ACCOUNT_NO, TransferField.ACCOUNT_HOLDER, TransferField.AMOUNT, TransferField.CONTENT);

    private final TransferLayoutRepository layouts;
    private final CashAccountRepository cashAccounts;
    private final CashScopes scopes;
    private final PlatformApi platform;

    TransferLayoutService(
            TransferLayoutRepository layouts,
            CashAccountRepository cashAccounts,
            CashScopes scopes,
            PlatformApi platform) {
        this.layouts = layouts;
        this.cashAccounts = cashAccounts;
        this.scopes = scopes;
        this.platform = platform;
    }

    /** Mẫu và số lần khai ({@code ETag}); 0 là quỹ chưa khai, đang dùng mẫu chung. */
    public record Declared(TransferFormat format, long revision) {}

    @PreAuthorize("hasAuthority('finance.cash-account:read')")
    @Transactional(readOnly = true)
    public Declared get(UUID cashAccountId) {
        requireBank(
                scopes.visible("finance.cash-account:read", cashAccountId).orElseThrow(() -> notFound(cashAccountId)));
        return layouts.findByCashAccountId(cashAccountId)
                .map(TransferLayoutService::declared)
                .orElse(new Declared(TransferFormat.DEFAULT, 0));
    }

    /**
     * Khai hoặc thay mẫu của quỹ.
     *
     * @throws BusinessException {@code NOT_FOUND}, {@code REFERENCE_INVALID}, {@code VALIDATION}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('finance.cash-account:update')")
    @Transactional
    public Declared change(UUID cashAccountId, long expectedRevision, TransferFormat format) {
        scopes.requireWrite("finance.cash-account:update", cashAccountId);
        // Khóa quỹ: hai người cùng khai lần đầu thì người sau thấy mẫu của người trước.
        requireBank(cashAccounts.findForUpdate(cashAccountId).orElseThrow(() -> notFound(cashAccountId)));
        requireValid(format);
        TransferLayout layout = layouts.findByCashAccountId(cashAccountId).orElse(null);
        if ((layout == null ? 0 : revision(layout)) != expectedRevision) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "Mẫu tệp chuyển tiền đã đổi; tải lại rồi thử lại.");
        }
        if (layout == null) {
            layout = new TransferLayout(cashAccountId, format);
        } else {
            layout.change(format);
        }
        TransferLayout saved = layouts.saveAndFlush(layout);
        platform.notifyChange(TOPIC, cashAccountId);
        return declared(saved);
    }

    /** Mẫu áp cho tệp của quỹ; người gọi đã kiểm quyền của lệnh chuyển tiền. */
    TransferFormat formatOf(UUID cashAccountId) {
        return layouts.findByCashAccountId(cashAccountId)
                .map(TransferLayout::format)
                .orElse(TransferFormat.DEFAULT);
    }

    private static void requireBank(CashAccount cash) {
        if (cash.getKind() != CashKind.BANK) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID,
                    "Quỹ \"" + cash.getName() + "\" là quỹ tiền mặt nên không có tệp chuyển tiền");
        }
    }

    private static void requireValid(TransferFormat format) {
        List<FieldViolation> violations = new ArrayList<>();
        Set<TransferField> seen = EnumSet.noneOf(TransferField.class);
        for (TransferFormat.Column column : format.columns()) {
            if (!seen.add(column.field())) {
                violations.add(new FieldViolation("columns", "Trường " + column.field() + " được khai hai lần."));
            }
        }
        for (TransferField field : REQUIRED) {
            if (!seen.contains(field)) {
                violations.add(new FieldViolation("columns", "Thiếu cột cho trường " + field + "."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Mẫu tệp chuyển tiền không hợp lệ.", violations);
        }
    }

    private static Declared declared(TransferLayout layout) {
        return new Declared(layout.format(), revision(layout));
    }

    private static long revision(TransferLayout layout) {
        Long version = layout.getVersion();
        return version == null ? 1 : version + 1;
    }

    private static BusinessException notFound(UUID cashAccountId) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy quỹ " + cashAccountId);
    }
}
