package vn.mep.maintenance.internal.equipment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Thiết bị, ánh xạ {@code mnt.equipment}. Mã không đổi sau khi tạo; không xóa. */
@Entity
@Table(schema = "mnt", name = "equipment")
@AuditTrail
public class Equipment extends TenantEntity {

    /**
     * Phần sửa được.
     *
     * @param workCenterId trung tâm công việc; trống với thiết bị ngoài xưởng
     * @param fixedAssetId thẻ tài sản cố định; một thẻ gắn được cho nhiều thiết bị
     */
    public record Content(
            String name,
            UUID orgUnitId,
            @Nullable UUID workCenterId,
            @Nullable UUID fixedAssetId,
            @Nullable String serialNo,
            @Nullable LocalDate inServiceOn) {}

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;

    @Column(name = "work_center_id")
    private @Nullable UUID workCenterId;

    @Column(name = "fixed_asset_id")
    private @Nullable UUID fixedAssetId;

    @Column(name = "serial_no", length = 100)
    private @Nullable String serialNo;

    @Column(name = "in_service_on")
    private @Nullable LocalDate inServiceOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private UsageStatus status = UsageStatus.ACTIVE;

    /** Dành cho JPA. */
    protected Equipment() {
        this.code = "";
        this.name = "";
        this.orgUnitId = new UUID(0, 0);
    }

    Equipment(String code, Content content) {
        this.code = code;
        this.name = content.name();
        this.orgUnitId = content.orgUnitId();
        change(content, UsageStatus.ACTIVE);
    }

    final void change(Content content, UsageStatus newStatus) {
        this.name = content.name();
        this.orgUnitId = content.orgUnitId();
        this.workCenterId = content.workCenterId();
        this.fixedAssetId = content.fixedAssetId();
        this.serialNo = content.serialNo();
        this.inServiceOn = content.inServiceOn();
        this.status = newStatus;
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

    public @Nullable UUID getWorkCenterId() {
        return workCenterId;
    }

    public @Nullable UUID getFixedAssetId() {
        return fixedAssetId;
    }

    public @Nullable String getSerialNo() {
        return serialNo;
    }

    public @Nullable LocalDate getInServiceOn() {
        return inServiceOn;
    }

    public UsageStatus getStatus() {
        return status;
    }
}
