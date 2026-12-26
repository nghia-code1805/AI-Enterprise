package vn.mep.manufacturing.internal.workcenter;

import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import vn.mep.manufacturing.internal.ManufacturingLocks;
import vn.mep.platform.kernel.ScheduledTenantTask;

/** Chốt giờ kế hoạch của hôm qua, mỗi đêm (ADR 0065). Chọn trung tâm theo ngày còn thiếu nên đêm nào không chạy thì đêm sau chốt bù. */
@Component
@Profile("worker")
class CapacityDaysTask implements ScheduledTenantTask {

    static final String NAME = "capacity-days";
    static final int BATCH_SIZE = 50;

    private final WorkCenterCapacityRepository capacities;
    private final CapacityDays days;
    private final ManufacturingLocks locks;

    CapacityDaysTask(WorkCenterCapacityRepository capacities, CapacityDays days, ManufacturingLocks locks) {
        this.capacities = capacities;
        this.days = days;
        this.locks = locks;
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
        locks.lock(CapacityService.LOCK);
        List<WorkCenterCapacity> missing = capacities.notClosedOn(days.yesterday(), Limit.of(BATCH_SIZE));
        return missing.stream().mapToInt(days::closeSome).sum();
    }
}
