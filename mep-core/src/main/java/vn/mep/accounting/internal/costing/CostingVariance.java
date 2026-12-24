package vn.mep.accounting.internal.costing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Phần chênh lệch giá của một mặt hàng theo nơi nhận, ánh xạ {@code acc.costing_run_variance}. */
@Entity
@Table(schema = "acc", name = "costing_run_variance")
class CostingVariance extends CostingRunLine<Costing.Variance> {

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "target", nullable = false)
    private Costing.VarianceTarget target;

    @Column(name = "warehouse_id")
    private @Nullable UUID warehouseId;

    @Column(name = "consignment", nullable = false)
    private boolean consignment;

    @Column(name = "production_order_id")
    private @Nullable UUID orderId;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    /** Dành cho JPA. */
    protected CostingVariance() {
        this.itemId = new UUID(0, 0);
        this.target = Costing.VarianceTarget.values()[0];
        this.quantity = BigDecimal.ZERO;
        this.amount = BigDecimal.ZERO;
    }

    CostingVariance(CostingRun run, int lineNo, Costing.Variance content) {
        super(run, lineNo);
        this.itemId = content.itemId();
        this.target = content.target();
        this.quantity = content.quantity();
        this.amount = content.amount();
        change(content);
    }

    @Override
    final void change(Costing.Variance content) {
        this.itemId = content.itemId();
        this.target = content.target();
        this.warehouseId = content.warehouseId();
        this.consignment = content.consignment();
        this.orderId = content.orderId();
        this.quantity = content.quantity();
        this.amount = content.amount();
    }

    @Override
    Costing.Variance content() {
        return new Costing.Variance(itemId, target, warehouseId, consignment, orderId, quantity, amount);
    }
}
