package vn.mep.manufacturing.internal.planning;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Giá kế hoạch của một bán thành phẩm hoặc sản phẩm từ một ngày, ánh xạ {@code mfg.planned_cost} (Q-7): VND cho một đơn vị cơ sở, dùng làm
 * giá tạm khi nhập kho. Chỉ thêm, không sửa (database chặn); nhập sai thì thêm dòng mới cùng ngày, dòng ghi sau thay dòng trước.
 */
@Entity
@Table(schema = "mfg", name = "planned_cost")
@AuditTrail
public class PlannedCost extends TenantEntity {

    /** Thứ tự ghi do database cấp (identity); không bao giờ ghi từ ứng dụng. */
    @Column(name = "seq", insertable = false, updatable = false)
    private @Nullable Long seq;

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "unit_cost", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal unitCost;

    /** Dành cho JPA. */
    protected PlannedCost() {
        this.itemId = new UUID(0L, 0L);
        this.effectiveFrom = LocalDate.EPOCH;
        this.unitCost = BigDecimal.ZERO;
    }

    PlannedCost(UUID itemId, LocalDate effectiveFrom, BigDecimal unitCost) {
        this.itemId = Objects.requireNonNull(itemId, "itemId");
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        this.unitCost = Amounts.unitPrice(unitCost);
    }

    public @Nullable Long getSeq() {
        return seq;
    }

    public UUID getItemId() {
        return itemId;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public BigDecimal getUnitCost() {
        return unitCost;
    }
}
