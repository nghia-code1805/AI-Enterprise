package vn.mep.maintenance.internal.plan;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;
import vn.mep.maintenance.internal.part.PartInput;
import vn.mep.maintenance.internal.part.PartLine;
import vn.mep.platform.kernel.AuditTrail;

/** Phụ tùng dự kiến của kế hoạch, ánh xạ {@code mnt.maintenance_plan_part}; chép sang phiếu lúc lập. */
@Entity
@Table(schema = "mnt", name = "maintenance_plan_part")
@AuditTrail
public class PlanPart extends PartLine {

    @Column(name = "maintenance_plan_id", nullable = false, updatable = false)
    private UUID maintenancePlanId;

    /** Dành cho JPA. */
    protected PlanPart() {
        this.maintenancePlanId = new UUID(0, 0);
    }

    PlanPart(UUID maintenancePlanId, PartInput input) {
        super(input);
        this.maintenancePlanId = maintenancePlanId;
    }

    public UUID getMaintenancePlanId() {
        return maintenancePlanId;
    }
}
