package vn.mep.platform.internal.approval;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Luồng duyệt của một loại chứng từ, ánh xạ {@code plt.approval_flow}: áp dụng cho chứng từ có giá trị trong khoảng
 * {@code [minAmount, maxAmount)}; nhiều luồng cùng khớp thì {@code priority} cao hơn thắng (ADR 0022). Các cấp duyệt nằm ở
 * {@link ApprovalFlowLevel}.
 */
@Entity
@Table(schema = "plt", name = "approval_flow")
@AuditTrail
public class ApprovalFlow extends TenantEntity {

    @Column(name = "doc_type", nullable = false, length = 30)
    private String docType;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "min_amount", precision = 19, scale = 0)
    private @Nullable BigDecimal minAmount;

    @Column(name = "max_amount", precision = 19, scale = 0)
    private @Nullable BigDecimal maxAmount;

    @Column(name = "priority", nullable = false)
    private int priority;

    @Column(name = "active", nullable = false)
    private boolean active;

    /** Dành cho JPA. */
    protected ApprovalFlow() {
        this.docType = "";
        this.name = "";
    }

    public ApprovalFlow(
            String docType,
            String name,
            @Nullable BigDecimal minAmount,
            @Nullable BigDecimal maxAmount,
            int priority,
            boolean active) {
        this.docType = Objects.requireNonNull(docType, "docType");
        this.name = Objects.requireNonNull(name, "name");
        this.minAmount = minAmount == null ? null : Amounts.vnd(minAmount);
        this.maxAmount = maxAmount == null ? null : Amounts.vnd(maxAmount);
        this.priority = priority;
        this.active = active;
    }

    public String getDocType() {
        return docType;
    }

    public String getName() {
        return name;
    }

    public @Nullable BigDecimal getMinAmount() {
        return minAmount;
    }

    public @Nullable BigDecimal getMaxAmount() {
        return maxAmount;
    }

    public int getPriority() {
        return priority;
    }

    public boolean isActive() {
        return active;
    }

    /** Đổi tên, khoảng giá trị, độ ưu tiên và trạng thái; loại chứng từ không đổi sau khi tạo. */
    public void update(
            String newName,
            @Nullable BigDecimal newMinAmount,
            @Nullable BigDecimal newMaxAmount,
            int newPriority,
            boolean newActive) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.minAmount = newMinAmount == null ? null : Amounts.vnd(newMinAmount);
        this.maxAmount = newMaxAmount == null ? null : Amounts.vnd(newMaxAmount);
        this.priority = newPriority;
        this.active = newActive;
    }
}
