package vn.mep.manufacturing.internal.planning;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Dự báo nhu cầu của một mặt hàng trong một tháng, ánh xạ {@code mfg.demand_forecast} (H-1). Số lượng theo đơn vị cơ sở. */
@Entity
@Table(schema = "mfg", name = "demand_forecast")
@AuditTrail
public class DemandForecast extends TenantEntity {

    @Column(name = "item_id", nullable = false, updatable = false)
    private UUID itemId;

    /** Ngày đầu tháng. */
    @Column(name = "month", nullable = false, updatable = false)
    private LocalDate month;

    @Column(name = "quantity", nullable = false, precision = 19, scale = 4)
    private BigDecimal quantity;

    /** Dành cho JPA. */
    protected DemandForecast() {
        this.itemId = new UUID(0L, 0L);
        this.month = LocalDate.EPOCH;
        this.quantity = BigDecimal.ZERO;
    }

    DemandForecast(UUID itemId, LocalDate month, BigDecimal quantity) {
        this.itemId = Objects.requireNonNull(itemId, "itemId");
        this.month = Objects.requireNonNull(month, "month");
        this.quantity = Amounts.quantity(quantity);
    }

    void change(BigDecimal newQuantity) {
        this.quantity = Amounts.quantity(newQuantity);
    }

    public UUID getItemId() {
        return itemId;
    }

    public LocalDate getMonth() {
        return month;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }
}
