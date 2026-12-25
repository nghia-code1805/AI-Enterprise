package vn.mep.maintenance.internal.order;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.maintenance.internal.order.MaintenanceOrder.Content;
import vn.mep.maintenance.internal.plan.MaintenancePlan;
import vn.mep.platform.PlatformApi;

/** Lập phiếu và cấp mã {@code PBT-<năm>-<6 chữ số>}. Người gọi đã giữ {@code MaintenanceLock} và đã kiểm điều kiện. */
@Component
class MaintenanceOrderFactory {

    static final String TOPIC = "mnt.maintenance_order";

    private final MaintenanceOrderRepository orders;
    private final PlatformApi platform;
    private final Clock clock;

    MaintenanceOrderFactory(MaintenanceOrderRepository orders, PlatformApi platform, Clock clock) {
        this.orders = orders;
        this.platform = platform;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    MaintenanceOrder repair(UUID equipmentId, Content content) {
        return saved(MaintenanceOrder.repair(nextCode(), equipmentId, content));
    }

    /** Phiếu của một kỳ: việc phải làm chép từ kế hoạch; hạn là hạn theo ngày, tới hạn theo giờ máy thì là hôm nay. */
    @Transactional(propagation = Propagation.MANDATORY)
    MaintenanceOrder periodic(MaintenancePlan plan, MaintenanceDueReason reason, @Nullable LocalDate plannedOn) {
        LocalDate byDate = plan.getNextDueOn();
        LocalDate due = byDate == null || reason == MaintenanceDueReason.HOURS ? LocalDate.now(clock) : byDate;
        BigDecimal estimated = plan.getEstimatedHours();
        return saved(MaintenanceOrder.periodic(
                nextCode(), plan, due, reason, new Content(plan.getWorkContent(), plannedOn, estimated)));
    }

    private MaintenanceOrder saved(MaintenanceOrder order) {
        MaintenanceOrder saved = orders.saveAndFlush(order);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private String nextCode() {
        String prefix = "PBT-" + LocalDate.now(clock).getYear() + "-";
        String last = orders.lastCode(prefix);
        int next = last == null ? 1 : Integer.parseInt(last.substring(prefix.length())) + 1;
        return prefix + String.format("%06d", next);
    }
}
