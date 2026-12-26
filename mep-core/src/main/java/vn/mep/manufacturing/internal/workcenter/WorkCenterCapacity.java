package vn.mep.manufacturing.internal.workcenter;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Năng lực của một trung tâm công việc (LX-1), ánh xạ {@code mfg.work_center_capacity}. */
@Entity
@Table(schema = "mfg", name = "work_center_capacity")
@AuditTrail
public class WorkCenterCapacity extends TenantEntity {

    /**
     * @param machineCount      số chỗ làm: số máy, hoặc số bàn khi làm tay
     * @param efficiencyPercent việc 8 giờ chuẩn ở mức 80 chiếm 10 giờ; chỉ dùng khi xếp lịch
     * @param shiftIds          ca thường ngày
     */
    public record Values(int machineCount, BigDecimal efficiencyPercent, List<UUID> shiftIds) {}

    @Column(name = "work_center_id", nullable = false, updatable = false)
    private UUID workCenterId = new UUID(0, 0);

    @Column(name = "machine_count", nullable = false)
    private int machineCount;

    @Column(name = "efficiency_percent", nullable = false, precision = 9, scale = 4)
    private BigDecimal efficiencyPercent = BigDecimal.ZERO;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "shift_ids", nullable = false, columnDefinition = "uuid[]")
    private UUID[] shiftIds = new UUID[0];

    @Column(name = "since", nullable = false, updatable = false)
    private LocalDate since = LocalDate.EPOCH;

    protected WorkCenterCapacity() {}

    WorkCenterCapacity(UUID workCenterId, LocalDate since) {
        this.workCenterId = workCenterId;
        this.since = since;
    }

    void change(Values values) {
        this.machineCount = values.machineCount();
        this.efficiencyPercent = Amounts.quantity(values.efficiencyPercent());
        this.shiftIds = values.shiftIds().toArray(UUID[]::new);
    }

    public UUID getWorkCenterId() {
        return workCenterId;
    }

    public Values values() {
        return new Values(machineCount, efficiencyPercent, List.of(shiftIds));
    }

    /** Ngày khai lần đầu; giờ kế hoạch chốt từ ngày này. */
    public LocalDate getSince() {
        return since;
    }

    /** Số lần khai ({@code ETag}): 1 là lần khai đầu, 0 dành cho trung tâm chưa khai. */
    long revision() {
        Long version = getVersion();
        return version == null ? 1 : version + 1;
    }
}
