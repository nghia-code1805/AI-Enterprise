package vn.mep.accounting.internal.costing;

import java.time.LocalDate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.StockDateGuard;

/**
 * Chốt ngày theo giá thành (thiết kế GĐ 3 mục 9.7): ngày không sau tháng chốt gần nhất thì kho và xưởng không ghi sổ thêm được. Khóa
 * {@value #LOCK}: ghi sổ kho giữ chia sẻ, chốt hoặc đảo giá thành giữ độc quyền ({@link #lockForCosting}), lấy trước mọi khóa khác.
 */
@Component
class CostingDateGuard implements StockDateGuard {

    private static final String LOCK = "acc.costing_date";

    private static final LocalDate FAR = LocalDate.of(9999, 12, 31);

    private final CostingRunRepository runs;
    private final AccountingLocks locks;

    CostingDateGuard(CostingRunRepository runs, AccountingLocks locks) {
        this.runs = runs;
        this.locks = locks;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireOpen(LocalDate date) {
        locks.shared(LOCK);
        runs.lastPostedBefore(FAR, DocumentStatus.POSTED)
                .filter(closed -> !date.isAfter(closed))
                .ifPresent(closed -> {
                    throw new BusinessException(
                            AccountingErrorCode.COSTING_CLOSED,
                            "Giá thành đã chốt tới ngày " + closed + " nên không ghi thêm được ngày " + date
                                    + "; dùng ngày sau đó, hoặc đảo chứng từ giá thành trước.");
                });
    }

    /** Chờ mọi lần ghi sổ kho đang chạy xong và chặn lần mới tới hết transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    void lockForCosting() {
        locks.exclusive(LOCK);
    }
}
