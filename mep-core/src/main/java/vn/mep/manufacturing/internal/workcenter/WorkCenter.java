package vn.mep.manufacturing.internal.workcenter;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Trung tâm công việc, ánh xạ {@code mfg.work_center}. Mã và phân xưởng không đổi sau khi tạo: phân xưởng quyết định nơi nhận chi phí
 * chung khi tính giá thành.
 */
@Entity
@Table(schema = "mfg", name = "work_center")
@AuditTrail
public class WorkCenter extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private UUID orgUnitId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private WorkCenterStatus status;

    /** Dành cho JPA. */
    protected WorkCenter() {
        this.code = "";
        this.name = "";
        this.orgUnitId = new UUID(0L, 0L);
        this.status = WorkCenterStatus.ACTIVE;
    }

    WorkCenter(String code, String name, UUID orgUnitId) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.orgUnitId = Objects.requireNonNull(orgUnitId, "orgUnitId");
        this.status = WorkCenterStatus.ACTIVE;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public WorkCenterStatus getStatus() {
        return status;
    }

    void update(String newName, WorkCenterStatus newStatus) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
