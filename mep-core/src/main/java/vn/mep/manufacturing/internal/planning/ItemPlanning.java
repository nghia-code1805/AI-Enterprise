package vn.mep.manufacturing.internal.planning;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Thông số hoạch định của một mặt hàng, ánh xạ {@code mfg.item_planning} (ADR 0053). Số lượng theo đơn vị cơ sở. */
@Entity
@Table(schema = "mfg", name = "item_planning")
@AuditTrail
public class ItemPlanning extends TenantEntity {

    /**
     * Nội dung thông số.
     *
     * @param leadTimeDays thời gian chờ từ lúc đặt tới lúc có hàng, tính bằng ngày
     * @param safetyStock  tồn an toàn
     * @param lotMultiple  bội số lô: đề xuất làm tròn lên theo số này; trống là không làm tròn
     */
    public record Content(
            ProcurementType procurement,
            int leadTimeDays,
            BigDecimal safetyStock,
            @Nullable BigDecimal lotMultiple) {}

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "procurement", nullable = false)
    private ProcurementType procurement;

    @Column(name = "lead_time_days", nullable = false)
    private int leadTimeDays;

    @Column(name = "safety_stock", nullable = false, precision = 19, scale = 4)
    private BigDecimal safetyStock;

    @Column(name = "lot_multiple", precision = 19, scale = 4)
    private @Nullable BigDecimal lotMultiple;

    /** Dành cho JPA. */
    protected ItemPlanning() {
        this.itemId = new UUID(0L, 0L);
        this.procurement = ProcurementType.BUY;
        this.safetyStock = BigDecimal.ZERO;
    }

    ItemPlanning(UUID itemId, Content content) {
        this();
        this.itemId = Objects.requireNonNull(itemId, "itemId");
        change(content);
    }

    void change(Content content) {
        this.procurement = content.procurement();
        this.leadTimeDays = content.leadTimeDays();
        this.safetyStock = Amounts.quantity(content.safetyStock());
        BigDecimal lot = content.lotMultiple();
        this.lotMultiple = lot == null ? null : Amounts.quantity(lot);
    }

    public UUID getItemId() {
        return itemId;
    }

    public ProcurementType getProcurement() {
        return procurement;
    }

    public int getLeadTimeDays() {
        return leadTimeDays;
    }

    public BigDecimal getSafetyStock() {
        return safetyStock;
    }

    public @Nullable BigDecimal getLotMultiple() {
        return lotMultiple;
    }
}
