package vn.mep.manufacturing.internal.workcenter;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import vn.mep.platform.kernel.TenantEntity;

/** Giờ kế hoạch đã chốt của một ngày đã qua, ánh xạ {@code mfg.capacity_day}. Dấu vết sửa nằm ở ngày riêng đã gây ra nó. */
@Entity
@Table(schema = "mfg", name = "capacity_day")
class CapacityDay extends TenantEntity {

    @Column(name = "work_center_id", nullable = false, updatable = false)
    private UUID workCenterId = new UUID(0, 0);

    @Column(name = "work_date", nullable = false, updatable = false)
    private LocalDate workDate = LocalDate.EPOCH;

    @Column(name = "planned_hours", nullable = false, precision = 19, scale = 4)
    private BigDecimal plannedHours = BigDecimal.ZERO;

    protected CapacityDay() {}

    CapacityDay(UUID workCenterId, LocalDate workDate, BigDecimal plannedHours) {
        this.workCenterId = workCenterId;
        this.workDate = workDate;
        this.plannedHours = plannedHours;
    }

    void change(BigDecimal hours) {
        this.plannedHours = hours;
    }
}
