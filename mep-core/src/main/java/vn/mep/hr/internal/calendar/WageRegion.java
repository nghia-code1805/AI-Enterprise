package vn.mep.hr.internal.calendar;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Vùng lương tối thiểu của một đơn vị từ một ngày, ánh xạ {@code hr.wage_region}; không sửa, sai thì xóa rồi thêm lại. */
@Entity
@Table(schema = "hr", name = "wage_region")
@AuditTrail
public class WageRegion extends TenantEntity {

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private UUID orgUnitId;

    @Enumerated(EnumType.STRING)
    @Column(name = "region", nullable = false, updatable = false, length = 10)
    private WageRegionCode region;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    /** Dành cho JPA. */
    protected WageRegion() {
        this.orgUnitId = new UUID(0L, 0L);
        this.region = WageRegionCode.I;
        this.effectiveFrom = LocalDate.EPOCH;
    }

    WageRegion(UUID orgUnitId, WageRegionCode region, LocalDate effectiveFrom) {
        this.orgUnitId = orgUnitId;
        this.region = region;
        this.effectiveFrom = effectiveFrom;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public WageRegionCode getRegion() {
        return region;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }
}
