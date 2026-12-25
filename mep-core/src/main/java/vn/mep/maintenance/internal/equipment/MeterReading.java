package vn.mep.maintenance.internal.equipment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Một lần đọc đồng hồ giờ máy, ánh xạ {@code mnt.meter_reading}; chỉ thêm, gõ sai thì loại kèm lý do. */
@Entity
@Table(schema = "mnt", name = "meter_reading")
@AuditTrail
public class MeterReading extends TenantEntity {

    @Column(name = "seq", insertable = false, updatable = false)
    private @Nullable Long seq;

    @Column(name = "equipment_id", nullable = false, updatable = false)
    private UUID equipmentId;

    @Column(name = "read_on", nullable = false, updatable = false)
    private LocalDate readOn;

    /** Chỉ số trên đồng hồ; với dòng thay đồng hồ là chỉ số đầu của đồng hồ mới. */
    @Column(name = "reading", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal reading;

    /** Chỉ số cuối của đồng hồ cũ, chỉ ở dòng thay đồng hồ. */
    @Column(name = "replaced_final", updatable = false, precision = 19, scale = 4)
    private @Nullable BigDecimal replacedFinal;

    @Column(name = "total_hours", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal totalHours;

    @Column(name = "maintenance_order_id", updatable = false)
    private @Nullable UUID maintenanceOrderId;

    @Column(name = "voided_at")
    private @Nullable Instant voidedAt;

    @Column(name = "voided_by")
    private @Nullable UUID voidedBy;

    @Column(name = "void_reason", length = 500)
    private @Nullable String voidReason;

    /** Dành cho JPA. */
    protected MeterReading() {
        this.equipmentId = new UUID(0, 0);
        this.readOn = LocalDate.EPOCH;
        this.reading = BigDecimal.ZERO;
        this.totalHours = BigDecimal.ZERO;
    }

    MeterReading(
            UUID equipmentId,
            LocalDate readOn,
            BigDecimal reading,
            @Nullable BigDecimal replacedFinal,
            BigDecimal totalHours,
            @Nullable UUID maintenanceOrderId) {
        this.equipmentId = equipmentId;
        this.readOn = readOn;
        this.reading = reading;
        this.replacedFinal = replacedFinal;
        this.totalHours = totalHours;
        this.maintenanceOrderId = maintenanceOrderId;
    }

    void markVoided(UUID by, Instant at, String reason) {
        this.voidedBy = by;
        this.voidedAt = at;
        this.voidReason = reason;
    }

    public UUID getEquipmentId() {
        return equipmentId;
    }

    public LocalDate getReadOn() {
        return readOn;
    }

    public BigDecimal getReading() {
        return reading;
    }

    public @Nullable BigDecimal getReplacedFinal() {
        return replacedFinal;
    }

    public BigDecimal getTotalHours() {
        return totalHours;
    }

    public @Nullable UUID getMaintenanceOrderId() {
        return maintenanceOrderId;
    }

    public @Nullable Instant getVoidedAt() {
        return voidedAt;
    }

    public @Nullable String getVoidReason() {
        return voidReason;
    }
}
