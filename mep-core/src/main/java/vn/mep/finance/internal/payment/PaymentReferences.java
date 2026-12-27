package vn.mep.finance.internal.payment;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.finance.internal.FinanceErrorCode;
import vn.mep.finance.internal.cash.CashAccount;
import vn.mep.finance.internal.cash.CashAccountRepository;
import vn.mep.finance.internal.cash.CashAccountStatus;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;

/** Đơn vị và quỹ của phiếu chi không trả cho đối tác. */
@Component
class PaymentReferences {

    private final CashAccountRepository cashAccounts;
    private final OrgUnitDirectory orgUnits;

    PaymentReferences(CashAccountRepository cashAccounts, OrgUnitDirectory orgUnits) {
        this.cashAccounts = cashAccounts;
        this.orgUnits = orgUnits;
    }

    /** Đơn vị và quỹ đang dùng, quỹ cùng đơn vị với phiếu; giữ khóa chia sẻ trên quỹ tới hết transaction. */
    void require(UUID orgUnitId, UUID cashAccountId) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(orgUnitId)) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        CashAccount cashAccount = cashAccounts.findForShare(cashAccountId).orElse(null);
        if (cashAccount == null || cashAccount.getStatus() != CashAccountStatus.ACTIVE) {
            violations.add(new FieldViolation("cashAccountId", "Quỹ đã ngừng dùng hoặc không có trong doanh nghiệp."));
        } else if (!cashAccount.getOrgUnitId().equals(orgUnitId)) {
            violations.add(new FieldViolation("cashAccountId", "Quỹ thuộc đơn vị khác với đơn vị lập phiếu."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    FinanceErrorCode.REFERENCE_INVALID, "Phiếu chi có tham chiếu không dùng được.", violations);
        }
    }
}
