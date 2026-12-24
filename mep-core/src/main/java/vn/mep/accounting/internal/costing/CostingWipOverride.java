package vn.mep.accounting.internal.costing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;

/** Dở dang cuối tháng kế toán nhập theo kiểm kê (Q-12), ánh xạ {@code acc.costing_wip_override}. */
@Entity
@Table(schema = "acc", name = "costing_wip_override")
@AuditTrail
class CostingWipOverride extends CostingRunLine<CostingWipOverride.Entry> {

    /** Dở dang theo kiểm kê của một lệnh: số sản phẩm hoặc tiền nguyên vật liệu, đúng một trong hai. */
    record Entry(
            UUID orderId,
            @Nullable BigDecimal wipQuantity,
            @Nullable BigDecimal materialAmount,
            String reason) {

        Entry {
            wipQuantity = wipQuantity == null ? null : wipQuantity.setScale(4);
            materialAmount = materialAmount == null ? null : materialAmount.setScale(0);
        }

        Costing.WipOverride toInput() {
            return new Costing.WipOverride(orderId, wipQuantity, materialAmount);
        }
    }

    @Column(name = "production_order_id", nullable = false)
    private UUID orderId;

    @Column(name = "wip_quantity", precision = 19, scale = 4)
    private @Nullable BigDecimal wipQuantity;

    @Column(name = "material_amount", precision = 19, scale = 0)
    private @Nullable BigDecimal materialAmount;

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    /** Dành cho JPA. */
    protected CostingWipOverride() {
        this.orderId = new UUID(0, 0);
        this.reason = "";
    }

    CostingWipOverride(CostingRun run, int lineNo, CostingWipOverride.Entry content) {
        super(run, lineNo);
        this.orderId = content.orderId();
        this.reason = content.reason();
        change(content);
    }

    @Override
    final void change(CostingWipOverride.Entry content) {
        this.orderId = content.orderId();
        this.wipQuantity = content.wipQuantity();
        this.materialAmount = content.materialAmount();
        this.reason = content.reason();
    }

    @Override
    CostingWipOverride.Entry content() {
        return new CostingWipOverride.Entry(orderId, wipQuantity, materialAmount, reason);
    }
}
