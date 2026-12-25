package vn.mep.maintenance.internal.order;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.maintenance.internal.MaintenanceLock;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.maintenance.internal.equipment.EquipmentRepository;
import vn.mep.maintenance.internal.plan.MaintenancePlan;
import vn.mep.maintenance.internal.plan.MaintenancePlanRepository;
import vn.mep.maintenance.internal.plan.PlanHours;
import vn.mep.platform.kernel.ScheduledTenantTask;

/**
 * Lập phiếu bảo trì tới hạn, mỗi đêm (TK-50, ADR 0064). Chọn theo trạng thái: kế hoạch đang dùng, chưa có phiếu mở, đã tới ngày báo trước
 * hoặc đủ giờ máy. Đêm nào không chạy thì đêm sau lập bù; chạy lại thì không còn kế hoạch nào thỏa.
 */
@Component
@Profile("worker")
class DueOrdersTask implements ScheduledTenantTask {

    static final String NAME = "maintenance-due-orders";
    static final int BATCH_SIZE = 200;

    private static final String WITHOUT_OPEN_ORDER = """
            select p.id from mnt.maintenance_plan p
            where p.status = 'ACTIVE'
              and not exists (select 1 from mnt.maintenance_order o where o.maintenance_plan_id = p.id and o.status = 'OPEN')
            """;

    private final MaintenanceLock lock;
    private final JdbcClient jdbc;
    private final MaintenancePlanRepository plans;
    private final EquipmentRepository equipment;
    private final PlanHours hours;
    private final MaintenanceOrderFactory factory;
    private final Clock clock;

    DueOrdersTask(
            MaintenanceLock lock,
            JdbcClient jdbc,
            MaintenancePlanRepository plans,
            EquipmentRepository equipment,
            PlanHours hours,
            MaintenanceOrderFactory factory,
            Clock clock) {
        this.lock = lock;
        this.jdbc = jdbc;
        this.plans = plans;
        this.equipment = equipment;
        this.hours = hours;
        this.factory = factory;
        this.clock = clock;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Set<String> permissions() {
        return Set.of();
    }

    @Override
    public int runBatch() {
        lock.acquire();
        int byDate = createByDate();
        return byDate > 0 ? byDate : createByHours();
    }

    private int createByDate() {
        List<UUID> due = jdbc.sql(WITHOUT_OPEN_ORDER
                        + " and p.next_due_on - p.lead_days <= :today order by p.next_due_on, p.code limit :batch")
                .param("today", LocalDate.now(clock))
                .param("batch", BATCH_SIZE)
                .query(UUID.class)
                .list();
        for (UUID id : due) {
            factory.periodic(plan(id), MaintenanceDueReason.DATE, null);
        }
        return due.size();
    }

    /** Giờ máy nằm ở đồng hồ hoặc ở phiếu báo của phân hệ sản xuất, nên phải tính cho từng kế hoạch. */
    private int createByHours() {
        List<UUID> byHours = jdbc.sql(WITHOUT_OPEN_ORDER + " and p.interval_hours is not null order by p.code")
                .query(UUID.class)
                .list();
        int created = 0;
        for (UUID id : byHours) {
            MaintenancePlan plan = plan(id);
            if (reached(plan)) {
                factory.periodic(plan, MaintenanceDueReason.HOURS, null);
                created++;
                if (created == BATCH_SIZE) {
                    break;
                }
            }
        }
        return created;
    }

    private boolean reached(MaintenancePlan plan) {
        BigDecimal limit = plan.getIntervalHours();
        Equipment machine = equipment.findById(plan.getEquipmentId()).orElse(null);
        BigDecimal used = machine == null ? null : hours.used(plan, machine);
        return limit != null && used != null && used.compareTo(limit) >= 0;
    }

    private MaintenancePlan plan(UUID id) {
        return plans.findById(id).orElseThrow(() -> new IllegalStateException("Mất kế hoạch " + id));
    }
}
