package vn.mep.accounting.internal.costing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Tiêu thức chia 622 ({@code LABOR}) hoặc 627 ({@code OVERHEAD}) của một đơn vị, ánh xạ {@code acc.cost_allocation_basis} (Q-10). Đơn vị
 * không có dòng thì chia theo giờ công.
 */
@Entity
@Table(schema = "acc", name = "cost_allocation_basis")
@AuditTrail
public class CostAllocationBasis extends TenantEntity {

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private UUID orgUnitId;

    @Enumerated(EnumType.STRING)
    @Column(name = "element", nullable = false, updatable = false)
    private CostElement element;

    @Enumerated(EnumType.STRING)
    @Column(name = "basis", nullable = false)
    private AllocationBasis basis;

    /** Dành cho JPA. */
    protected CostAllocationBasis() {
        this.orgUnitId = new UUID(0, 0);
        this.element = CostElement.OVERHEAD;
        this.basis = AllocationBasis.LABOR_HOURS;
    }

    CostAllocationBasis(UUID orgUnitId, CostElement element, AllocationBasis basis) {
        this.orgUnitId = orgUnitId;
        this.element = element;
        this.basis = basis;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public CostElement getElement() {
        return element;
    }

    public AllocationBasis getBasis() {
        return basis;
    }

    void change(AllocationBasis newBasis) {
        this.basis = newBasis;
    }
}
