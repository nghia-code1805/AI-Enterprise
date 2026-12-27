package vn.mep.accounting.internal.allocation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Đọc thẻ chi phí chờ phân bổ ({@code accounting.deferred-expense:read}) và đổi tên, bộ phận chịu chi phí, tài khoản chi phí
 * ({@code :update}; ADR 0039). Thẻ sinh ra khi duyệt chứng từ ghi nhận và đổi số đã phân bổ khi chứng từ phân bổ ghi sổ hay bị đảo,
 * nên không có API tạo hay sửa số liệu.
 */
@Service
public class DeferredExpenseService {

    static final String TOPIC = "acc.deferred_expense";

    private final DeferredExpenseRepository cards;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;

    DeferredExpenseService(DeferredExpenseRepository cards, OrgUnitDirectory orgUnits, PlatformApi platform) {
        this.cards = cards;
        this.orgUnits = orgUnits;
        this.platform = platform;
    }

    /** Thẻ của tenant, lọc theo bộ phận chịu chi phí nếu có. */
    @PreAuthorize("hasAuthority('accounting.deferred-expense:read')")
    @Transactional(readOnly = true)
    public Page<DeferredExpense> page(@Nullable UUID orgUnitId, Pageable pageable) {
        return orgUnitId == null ? cards.findAll(pageable) : cards.findByOrgUnit(orgUnitId, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.deferred-expense:read')")
    @Transactional(readOnly = true)
    public DeferredExpense get(UUID id) {
        return find(id);
    }

    /**
     * Đổi tên, bộ phận chịu chi phí và tài khoản chi phí của thẻ. Chỉ ảnh hưởng chứng từ phân bổ lập sau; chứng từ đã lập giữ dòng đã
     * chép.
     *
     * @throws BusinessException {@code VALIDATION}, {@code DEFERRED_EXPENSE_INVALID}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('accounting.deferred-expense:update')")
    @Transactional
    public DeferredExpense update(UUID id, long expectedVersion, String name, UUID orgUnitId, String expenseAccount) {
        DeferredExpense card = find(id);
        ETags.requireVersion(card, expectedVersion);
        List<FieldViolation> violations = new ArrayList<>();
        if (card.getStatus() != DeferredExpenseStatus.ACTIVE) {
            violations.add(new FieldViolation(
                    "status",
                    card.getStatus() == DeferredExpenseStatus.CANCELLED
                            ? "Thẻ đã hủy, không sửa được."
                            : "Thẻ đã kết thúc sớm, không sửa được."));
        }
        if (!DeferredExpenseRecognitionService.isExpenseAccount(expenseAccount)) {
            violations.add(new FieldViolation(
                    "expenseAccount", "Chi phí phân bổ phải là tài khoản bắt đầu bằng 627, 641, 642."));
        }
        if (!orgUnits.existsActive(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Bộ phận chịu chi phí không có hoặc đã ngừng dùng."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.DEFERRED_EXPENSE_INVALID, "Thẻ chi phí chờ phân bổ không hợp lệ.", violations);
        }
        card.reassign(name, orgUnitId, expenseAccount);
        DeferredExpense saved = cards.saveAndFlush(card);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    private DeferredExpense find(UUID id) {
        return cards.findById(id)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Không tìm thấy thẻ chi phí chờ phân bổ " + id));
    }
}
