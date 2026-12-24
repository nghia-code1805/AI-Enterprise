package vn.mep.accounting.internal.costing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;

/** Chi phí vượt mức bình thường kế toán nhập kèm lý do (Q-13), ánh xạ {@code acc.costing_exclusion}. */
@Entity
@Table(schema = "acc", name = "costing_exclusion")
@AuditTrail
class CostingExclusion extends CostingRunLine<CostingExclusion.Entry> {

    /**
     * Phần vượt mức: của một lệnh hoặc của chi phí chung một đơn vị, đúng một trong hai.
     *
     * @param accountCode tài khoản đang giữ chi phí; 154 là lấy ra khỏi dở dang đầu tháng của lệnh
     */
    record Entry(
            @Nullable UUID orderId, @Nullable UUID orgUnitId, String accountCode, BigDecimal amount, String reason) {

        Entry {
            amount = amount.setScale(0);
        }

        Costing.Exclusion toInput() {
            return new Costing.Exclusion(orderId, orgUnitId, accountCode, amount);
        }
    }

    @Column(name = "production_order_id")
    private @Nullable UUID orderId;

    @Column(name = "org_unit_id")
    private @Nullable UUID orgUnitId;

    @Column(name = "account_code", nullable = false, length = 20)
    private String accountCode;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    /** Dành cho JPA. */
    protected CostingExclusion() {
        this.accountCode = "";
        this.amount = BigDecimal.ZERO;
        this.reason = "";
    }

    CostingExclusion(CostingRun run, int lineNo, CostingExclusion.Entry content) {
        super(run, lineNo);
        this.accountCode = content.accountCode();
        this.amount = content.amount();
        this.reason = content.reason();
        change(content);
    }

    @Override
    final void change(CostingExclusion.Entry content) {
        this.orderId = content.orderId();
        this.orgUnitId = content.orgUnitId();
        this.accountCode = content.accountCode();
        this.amount = content.amount();
        this.reason = content.reason();
    }

    @Override
    CostingExclusion.Entry content() {
        return new CostingExclusion.Entry(orderId, orgUnitId, accountCode, amount, reason);
    }
}
