package vn.mep.inventory.internal.stock;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Phương pháp giá xuất kho của tenant (ADR 0046): một dòng mỗi tenant; thiếu dòng là bình quân di động. */
@Entity
@Table(schema = "inv", name = "costing_policy")
@AuditTrail
public class CostingPolicy extends TenantEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false)
    private CostingMethod method;

    protected CostingPolicy() {
        this.method = CostingMethod.MOVING_AVERAGE;
    }

    CostingPolicy(CostingMethod method) {
        this.method = method;
    }

    public CostingMethod getMethod() {
        return method;
    }

    void change(CostingMethod method) {
        this.method = method;
    }
}
