package vn.mep.accounting.internal.costing;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Ghi chênh lệch giá thành của hàng đã rời kho theo từng mặt hàng ({@code acc.costing_run_late_variance}, chỉ thêm), cùng transaction với
 * bút toán {@code COSTING_LATE}. Bút toán chỉ mang tổng; báo cáo lãi gộp cần biết mặt hàng (thiết kế GĐ 5 mục 4.3).
 */
@Component
class CostingLateVariances {

    private final JdbcClient jdbc;
    private final Clock clock;

    CostingLateVariances(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void record(UUID runId, LocalDate entryDate, List<CostingJournal.LateVariance> variances) {
        Timestamp now = Timestamp.from(clock.instant());
        UUID actor = TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID);
        for (CostingJournal.LateVariance part : variances) {
            if (part.warehouseId() != null || part.amount().signum() == 0) {
                continue; // phần vẫn còn trong kho đã có ở inv.cost_adjustment
            }
            jdbc.sql("""
                            insert into acc.costing_run_late_variance (id, tenant_id, costing_run_id, entry_date, item_id, target,
                                production_order_id, amount, created_at, created_by)
                            values (:id, :tenant, :run, :date, :item, :target, :order, :amount, :now, :actor)
                            """)
                    .param("id", Ids.newId())
                    .param("tenant", TenantContext.requireTenantId())
                    .param("run", runId)
                    .param("date", entryDate)
                    .param("item", part.itemId())
                    .param("target", part.order() == null ? "COGS" : "ORDER")
                    .param("order", part.order() == null ? null : part.order().id())
                    .param("amount", part.amount())
                    .param("now", now)
                    .param("actor", actor)
                    .update();
        }
    }
}
