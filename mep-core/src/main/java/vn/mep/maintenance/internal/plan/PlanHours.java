package vn.mep.maintenance.internal.plan;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.maintenance.internal.equipment.MeterService;
import vn.mep.manufacturing.ManufacturingApi;

/** Giờ máy đã chạy từ mốc của kỳ, theo nguồn giờ của kế hoạch. */
@Component
public class PlanHours {

    private final MeterService meters;
    private final ManufacturingApi manufacturing;
    private final Clock clock;

    PlanHours(MeterService meters, ManufacturingApi manufacturing, Clock clock) {
        this.meters = meters;
        this.manufacturing = manufacturing;
        this.clock = clock;
    }

    /** Trống khi kế hoạch không tính theo giờ. */
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable BigDecimal used(MaintenancePlan plan, Equipment machine) {
        HourSource source = plan.getHourSource();
        if (source == null) {
            return null;
        }
        return switch (source) {
            case METER -> meterHours(plan);
            case WORK_CENTER -> workCenterHours(machine.getWorkCenterId(), plan.getCycleStartOn());
        };
    }

    private BigDecimal meterHours(MaintenancePlan plan) {
        BigDecimal start = plan.getCycleStartHours();
        BigDecimal now =
                meters.totalHours(plan.getEquipmentId(), LocalDate.now(clock)).orElse(BigDecimal.ZERO);
        return start == null ? BigDecimal.ZERO : now.subtract(start);
    }

    private BigDecimal workCenterHours(@Nullable UUID workCenterId, LocalDate after) {
        return workCenterId == null ? BigDecimal.ZERO : manufacturing.machineHours(workCenterId, after);
    }
}
