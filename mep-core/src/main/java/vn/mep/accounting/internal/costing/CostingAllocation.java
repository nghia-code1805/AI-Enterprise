package vn.mep.accounting.internal.costing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/** Phần 622, 627 chung của một đơn vị chia cho một lệnh, ánh xạ {@code acc.costing_run_allocation}. */
@Entity
@Table(schema = "acc", name = "costing_run_allocation")
class CostingAllocation extends CostingRunLine<Costing.Allocation> {

    @Column(name = "account_code", nullable = false, length = 20)
    private String accountCode;

    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;

    @Column(name = "production_order_id", nullable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "basis", nullable = false)
    private AllocationBasis basis;

    @Column(name = "weight", nullable = false, precision = 19, scale = 4)
    private BigDecimal weight;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA. */
    protected CostingAllocation() {
        this.accountCode = "";
        this.orgUnitId = new UUID(0, 0);
        this.orderId = new UUID(0, 0);
        this.basis = AllocationBasis.values()[0];
        this.weight = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
    }

    CostingAllocation(CostingRun run, int lineNo, Costing.Allocation content) {
        super(run, lineNo);
        this.accountCode = content.accountCode();
        this.orgUnitId = content.orgUnitId();
        this.orderId = content.orderId();
        this.basis = content.basis();
        this.weight = content.weight();
        this.amount = content.amount();
        change(content);
    }

    @Override
    final void change(Costing.Allocation content) {
        this.accountCode = content.accountCode();
        this.orgUnitId = content.orgUnitId();
        this.orderId = content.orderId();
        this.basis = content.basis();
        this.weight = content.weight();
        this.amount = content.amount();
    }

    @Override
    Costing.Allocation content() {
        return new Costing.Allocation(accountCode, orgUnitId, orderId, basis, weight, amount);
    }
}
