package vn.mep.accounting.internal.costing;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.manufacturing.ProductionActivity;

/** Một tháng chưa chốt giá thành có gì phải chốt không. */
@Component
class CostingMonths {

    private final CostingLedgerReader ledger;
    private final ManufacturingApi manufacturing;

    CostingMonths(CostingLedgerReader ledger, ManufacturingApi manufacturing) {
        this.ledger = ledger;
        this.manufacturing = manufacturing;
    }

    /** Cuối tháng còn số dư 621, 622, 627, tháng có nhập sản phẩm, hoặc có lệnh đóng trong tháng còn dở dang. */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean needsCosting(YearMonth month) {
        LocalDate end = month.atEndOfMonth();
        if (!ledger.costs(end).isEmpty()) {
            return true;
        }
        Set<UUID> inProgress = ledger.workInProgress(end).keySet();
        return manufacturing.activity(month).stream().anyMatch(order -> needsCosting(order, inProgress));
    }

    private static boolean needsCosting(ProductionActivity order, Set<UUID> inProgress) {
        return order.receivedInMonth().signum() != 0
                || order.receivedAmountInMonth().signum() != 0
                || (order.closed() && inProgress.contains(order.order().id()));
    }
}
