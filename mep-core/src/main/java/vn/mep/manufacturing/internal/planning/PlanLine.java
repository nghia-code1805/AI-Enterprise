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
 * Một dòng kế hoạch sản xuất tổng (MPS), ánh xạ {@code mfg.plan_line} (ADR 0053): cần bao nhiêu mặt hàng vào ngày nào. Người lập kế hoạch
 * giữ danh sách này; hệ thống không tự thêm, sửa hay trừ dòng. Số lượng theo đơn vị cơ sở.
 */
@Entity
@Table(schema = "mfg", name = "plan_line")
@AuditTrail
public class PlanLine extends TenantEntity {

    /** Nội dung một dòng. */
    public record Content(
            LocalDate dueDate,
            BigDecimal quantity,
            @Nullable String note) {}

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "note", length = 500)
    private @Nullable String note;

    /** Dành cho JPA. */
    protected PlanLine() {
        this.itemId = new UUID(0L, 0L);
        this.dueDate = LocalDate.EPOCH;
        this.quantity = BigDecimal.ZERO;
    }

    PlanLine(UUID itemId, Content content) {
        this();
        this.itemId = Objects.requireNonNull(itemId, "itemId");
        change(content);
    }

    void change(Content content) {
        this.dueDate = content.dueDate();
        this.quantity = Amounts.quantity(content.quantity());
        this.note = content.note();
    }

    public UUID getItemId() {
        return itemId;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public @Nullable String getNote() {
        return note;
    }
}
