package vn.mep.maintenance.internal.plan;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Kế hoạch bảo trì định kỳ, ánh xạ {@code mnt.maintenance_plan}. Mã và thiết bị không đổi sau khi tạo. */
@Entity
@Table(schema = "mnt", name = "maintenance_plan")
@AuditTrail
public class MaintenancePlan extends TenantEntity {

    /**
     * Nội dung kế hoạch. Có số ngày, số giờ hoặc cả hai; có cả hai thì cái nào tới trước là tới hạn.
     *
     * @param leadDays     lập phiếu trước ngày tới hạn bấy nhiêu ngày, chỉ có nghĩa với số ngày
     * @param cycleStartOn mốc tính kỳ: ngày làm gần nhất, hoặc ngày bỏ qua kỳ
     * @param nextDueOn    ngày tới hạn đặt tay; trống thì bằng mốc cộng số ngày
     */
    public record Content(
            String name,
            String workContent,
            @Nullable Integer intervalDays,
            @Nullable BigDecimal intervalHours,
            @Nullable HourSource hourSource,
            int leadDays,
            @Nullable BigDecimal estimatedHours,
            LocalDate cycleStartOn,
            @Nullable LocalDate nextDueOn) {}

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "equipment_id", nullable = false, updatable = false)
    private UUID equipmentId;

    @Column(name = "work_content", nullable = false, length = 2000)
    private String workContent;

    @Column(name = "interval_days")
    private @Nullable Integer intervalDays;

    @Column(name = "interval_hours", precision = 19, scale = 4)
    private @Nullable BigDecimal intervalHours;

    @Enumerated(EnumType.STRING)
    @Column(name = "hour_source")
    private @Nullable HourSource hourSource;

    @Column(name = "lead_days", nullable = false)
    private int leadDays;

    @Column(name = "estimated_hours", precision = 19, scale = 4)
    private @Nullable BigDecimal estimatedHours;

    @Column(name = "cycle_start_on", nullable = false)
    private LocalDate cycleStartOn;

    @Column(name = "cycle_start_hours", precision = 19, scale = 4)
    private @Nullable BigDecimal cycleStartHours;

    @Column(name = "last_done_on")
    private @Nullable LocalDate lastDoneOn;

    @Column(name = "next_due_on")
    private @Nullable LocalDate nextDueOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private UsageStatus status = UsageStatus.ACTIVE;

    @Column(name = "parts_warehouse_id")
    private @Nullable UUID partsWarehouseId;

    /** Dành cho JPA. */
    protected MaintenancePlan() {
        this.code = "";
        this.name = "";
        this.equipmentId = new UUID(0, 0);
        this.workContent = "";
        this.cycleStartOn = LocalDate.EPOCH;
    }

    MaintenancePlan(String code, UUID equipmentId, Content content, @Nullable BigDecimal cycleStartHours) {
        this.code = code;
        this.equipmentId = equipmentId;
        this.name = content.name();
        this.workContent = content.workContent();
        this.cycleStartOn = content.cycleStartOn();
        this.lastDoneOn = content.cycleStartOn();
        change(content, cycleStartHours, UsageStatus.ACTIVE);
    }

    /** @param startHours giờ cộng dồn của đồng hồ tại mốc, chỉ với nguồn {@code METER} */
    final void change(Content content, @Nullable BigDecimal startHours, UsageStatus newStatus) {
        this.name = content.name();
        this.workContent = content.workContent();
        this.intervalDays = content.intervalDays();
        this.intervalHours = content.intervalHours();
        this.hourSource = content.hourSource();
        this.leadDays = content.leadDays();
        this.estimatedHours = content.estimatedHours();
        this.status = newStatus;
        if (!content.cycleStartOn().equals(this.cycleStartOn)) {
            this.lastDoneOn = content.cycleStartOn();
        }
        LocalDate due = content.nextDueOn();
        restart(content.cycleStartOn(), startHours);
        if (due != null) {
            this.nextDueOn = due;
        }
    }

    /** Làm xong ngày {@code doneOn}: kỳ sau tính từ ngày đó, không từ ngày tới hạn (TK-51). */
    public void done(LocalDate doneOn, @Nullable BigDecimal meterHours) {
        this.lastDoneOn = doneOn;
        restart(doneOn, meterHours);
    }

    /** Bỏ qua kỳ này: kỳ sau tính từ {@code day}, lần làm gần nhất không đổi (TK-53). */
    public void skip(LocalDate day, @Nullable BigDecimal meterHours) {
        restart(day, meterHours);
    }

    /** Ngừng theo thiết bị. */
    void retire() {
        this.status = UsageStatus.INACTIVE;
    }

    private void restart(LocalDate from, @Nullable BigDecimal meterHours) {
        this.cycleStartOn = from;
        this.cycleStartHours = hourSource == HourSource.METER ? meterHours : null;
        Integer days = intervalDays;
        this.nextDueOn = days == null ? null : from.plusDays(days);
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public UUID getEquipmentId() {
        return equipmentId;
    }

    public String getWorkContent() {
        return workContent;
    }

    public @Nullable Integer getIntervalDays() {
        return intervalDays;
    }

    public @Nullable BigDecimal getIntervalHours() {
        return intervalHours;
    }

    public @Nullable HourSource getHourSource() {
        return hourSource;
    }

    public int getLeadDays() {
        return leadDays;
    }

    public @Nullable BigDecimal getEstimatedHours() {
        return estimatedHours;
    }

    public LocalDate getCycleStartOn() {
        return cycleStartOn;
    }

    public @Nullable BigDecimal getCycleStartHours() {
        return cycleStartHours;
    }

    public @Nullable LocalDate getLastDoneOn() {
        return lastDoneOn;
    }

    public @Nullable LocalDate getNextDueOn() {
        return nextDueOn;
    }

    public UsageStatus getStatus() {
        return status;
    }

    /** Kho lấy phụ tùng. */
    public @Nullable UUID getPartsWarehouseId() {
        return partsWarehouseId;
    }

    void takePartsFrom(@Nullable UUID warehouseId) {
        this.partsWarehouseId = warehouseId;
    }
}
