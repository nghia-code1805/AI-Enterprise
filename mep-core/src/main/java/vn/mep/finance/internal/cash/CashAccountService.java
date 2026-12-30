package vn.mep.finance.internal.cash;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.FinanceLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.TextSearch;

/**
 * Quỹ tiền mặt và tài khoản ngân hàng của doanh nghiệp (ADR 0035): mở, sửa, ngừng dùng; quyền {@code finance.cash-account:*}
 * kiểm ở đây. Quỹ thuộc một đơn vị tổ chức đang dùng và mang số hiệu tài khoản sổ cái (111x cho tiền mặt, 112x cho ngân hàng);
 * {@code finance} không gọi {@code accounting} nên không kiểm số hiệu có hạch toán được không: sai thì sự kiện thu chi vào hàng
 * đợi lỗi của kế toán (ADR 0033).
 */
@Service
public class CashAccountService {

    static final String LOCK = "fin.cash_account";

    static final String TOPIC = "fin.cash_account";

    private static final String READ = "finance.cash-account:read";

    private final CashAccountRepository accounts;
    private final List<CashAccountUsage> usages;
    private final OrgUnitDirectory orgUnits;
    private final FinanceLocks locks;
    private final PlatformApi platform;
    private final DataScopes scopes;

    CashAccountService(
            CashAccountRepository accounts,
            List<CashAccountUsage> usages,
            OrgUnitDirectory orgUnits,
            FinanceLocks locks,
            PlatformApi platform,
            DataScopes scopes) {
        this.accounts = accounts;
        this.usages = usages;
        this.orgUnits = orgUnits;
        this.locks = locks;
        this.platform = platform;
        this.scopes = scopes;
    }

    /** Điều kiện của danh sách; trống là không lọc. */
    public record Filter(
            @Nullable String q,
            @Nullable CashAccountStatus status,
            @Nullable CashKind kind,
            @Nullable UUID orgUnitId) {}

    /** Quỹ ở phạm vi của người xem. */
    @PreAuthorize("hasAuthority('finance.cash-account:read')")
    @Transactional(readOnly = true)
    public Page<CashAccount> page(Filter filter, Pageable pageable) {
        Specification<CashAccount> visible = scopes.of(READ).in("orgUnitId");
        return accounts.findAll(
                visible.and(TextSearch.equal("status", filter.status()))
                        .and(TextSearch.equal("kind", filter.kind()))
                        .and(TextSearch.equal("orgUnitId", filter.orgUnitId()))
                        .and(TextSearch.of(filter.q()).in("code", "name", "bankName", "bankAccountNo")),
                pageable);
    }

    @PreAuthorize("hasAuthority('finance.cash-account:read')")
    @Transactional(readOnly = true)
    public CashAccount get(UUID id) {
        DataScope scope = scopes.of(READ);
        return accounts.findById(id)
                .filter(account -> scope.contains(account.getOrgUnitId()))
                .orElseThrow(() -> notFound(id));
    }

    /**
     * Mở quỹ.
     *
     * @throws BusinessException {@code CODE_TAKEN}, {@code REFERENCE_INVALID}, {@code VALIDATION}
     */
    @PreAuthorize("hasAuthority('finance.cash-account:create')")
    @Transactional
    public CashAccount create(
            String code,
            String name,
            CashKind kind,
            String ledgerAccountCode,
            UUID orgUnitId,
            @Nullable String bankName,
            @Nullable String bankAccountNo) {
        scopes.requireWriteScope("finance.cash-account:create", orgUnitId, "quỹ");
        locks.lock(LOCK);
        if (accounts.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(FinanceErrorCode.CODE_TAKEN, "Mã quỹ \"" + code + "\" đã được dùng");
        }
        List<FieldViolation> violations = bankViolations(kind, bankName, bankAccountNo);
        if (!ledgerAccountCode.startsWith(kind.ledgerPrefix())) {
            violations.add(new FieldViolation(
                    "ledgerAccountCode",
                    "Số hiệu sổ cái của quỹ " + (kind == CashKind.CASH ? "tiền mặt" : "ngân hàng")
                            + " phải bắt đầu bằng " + kind.ledgerPrefix() + "."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Quỹ không hợp lệ.", violations);
        }
        requireActiveOrgUnit(orgUnitId);
        CashAccount saved = accounts.saveAndFlush(
                new CashAccount(code, name, kind, ledgerAccountCode, orgUnitId, bankName, bankAccountNo));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /**
     * Sửa tên, thông tin ngân hàng và trạng thái (mã, loại, số hiệu sổ cái và đơn vị không đổi).
     *
     * @throws BusinessException {@code CONFLICT}, {@code IN_USE}, {@code REFERENCE_INVALID}, {@code VALIDATION}
     */
    @PreAuthorize("hasAuthority('finance.cash-account:update')")
    @Transactional
    public CashAccount update(
            UUID id,
            long expectedVersion,
            String name,
            @Nullable String bankName,
            @Nullable String bankAccountNo,
            CashAccountStatus status) {
        locks.lock(LOCK);
        CashAccount account = accounts.findForUpdate(id).orElseThrow(() -> notFound(id));
        scopes.requireWriteScope("finance.cash-account:update", account.getOrgUnitId(), "quỹ");
        ETags.requireVersion(account, expectedVersion);
        List<FieldViolation> violations = bankViolations(account.getKind(), bankName, bankAccountNo);
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Quỹ không hợp lệ.", violations);
        }
        boolean deactivating = status == CashAccountStatus.INACTIVE && account.getStatus() == CashAccountStatus.ACTIVE;
        boolean reactivating = status == CashAccountStatus.ACTIVE && account.getStatus() == CashAccountStatus.INACTIVE;
        if (reactivating) {
            requireActiveOrgUnit(account.getOrgUnitId());
        }
        if (deactivating && usages.stream().anyMatch(usage -> usage.hasUnpostedDocuments(id))) {
            throw new BusinessException(
                    FinanceErrorCode.IN_USE,
                    "Quỹ \"" + account.getName() + "\" còn phiếu chưa ghi sổ; ghi sổ hoặc xóa các phiếu đó trước");
        }
        account.update(name, bankName, bankAccountNo, status);
        CashAccount saved = accounts.saveAndFlush(account);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /** Quỹ tiền mặt chỉ có tên; tài khoản ngân hàng bắt buộc số tài khoản. */
    private static List<FieldViolation> bankViolations(
            CashKind kind, @Nullable String bankName, @Nullable String bankAccountNo) {
        List<FieldViolation> violations = new ArrayList<>();
        if (kind == CashKind.BANK && (bankAccountNo == null || bankAccountNo.isBlank())) {
            violations.add(new FieldViolation("bankAccountNo", "Tài khoản ngân hàng phải có số tài khoản."));
        }
        if (kind == CashKind.CASH && bankName != null) {
            violations.add(new FieldViolation("bankName", "Quỹ tiền mặt không có thông tin ngân hàng."));
        }
        if (kind == CashKind.CASH && bankAccountNo != null) {
            violations.add(new FieldViolation("bankAccountNo", "Quỹ tiền mặt không có thông tin ngân hàng."));
        }
        return violations;
    }

    private void requireActiveOrgUnit(UUID orgUnitId) {
        if (!orgUnits.existsActive(orgUnitId)) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID,
                    "Đơn vị tổ chức của quỹ đã ngừng dùng hoặc không có trong doanh nghiệp");
        }
    }

    static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy quỹ " + id);
    }
}
