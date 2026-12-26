package vn.mep.maintenance.internal.downtime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Một lần dừng của thiết bị, ánh xạ {@code mnt.downtime}. Đơn vị và trung tâm công việc chép của thiết bị lúc ghi. */
@Entity
@Table(schema = "mnt", name = "downtime")
@AuditTrail
public class Downtime extends TenantEntity {

    /**
     * Phần sửa được.
     *
     * @param endedAt       trống là còn đang dừng, khi đó {@code lostHours} cũng trống
     * @param expectedEndAt dự kiến chạy lại, không bắt buộc; lịch xưởng không xếp việc vào máy trước giờ này
     * @param lostHours     giờ mất sản xuất, không quá số giờ đồng hồ của lần dừng
     */
    public record Content(
            Instant startedAt,
            @Nullable Instant endedAt,
            @Nullable Instant expectedEndAt,
            @Nullable BigDecimal lostHours,
            DowntimeReason reason,
            @Nullable String note) {}

    @Column(name = "equipment_id", nullable = false, updatable = false)
    private UUID equipmentId;

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private UUID orgUnitId;

    @Column(name = "work_center_id", updatable = false)
    private @Nullable UUID workCenterId;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private @Nullable Instant endedAt;

    @Column(name = "expected_end_at")
    private @Nullable Instant expectedEndAt;

    @Column(name = "lost_hours", precision = 19, scale = 4)
    private @Nullable BigDecimal lostHours;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false)
    private DowntimeReason reason;

    @Column(name = "note", length = 500)
    private @Nullable String note;

    @Column(name = "cancelled_at")
    private @Nullable Instant cancelledAt;

    @Column(name = "cancelled_by")
    private @Nullable UUID cancelledBy;

    @Column(name = "cancel_reason", length = 500)
    private @Nullable String cancelReason;

    /** Dành cho JPA. */
    protected Downtime() {
        this.equipmentId = new UUID(0, 0);
        this.orgUnitId = this.equipmentId;
        this.startedAt = Instant.EPOCH;
        this.reason = DowntimeReason.OTHER;
    }

    Downtime(Equipment machine, Content content) {
        this.equipmentId = machine.requireId();
        this.orgUnitId = machine.getOrgUnitId();
        this.workCenterId = machine.getWorkCenterId();
        this.startedAt = content.startedAt();
        this.reason = content.reason();
        change(content);
    }

    final void change(Content content) {
        this.startedAt = content.startedAt();
        this.endedAt = content.endedAt();
        this.expectedEndAt = content.expectedEndAt();
        this.lostHours = content.lostHours();
        this.reason = content.reason();
        this.note = content.note();
    }

    void cancel(String why, UUID by, Instant at) {
        this.cancelReason = why;
        this.cancelledBy = by;
        this.cancelledAt = at;
    }

    public UUID getEquipmentId() {
        return equipmentId;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public @Nullable UUID getWorkCenterId() {
        return workCenterId;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public @Nullable Instant getEndedAt() {
        return endedAt;
    }

    public @Nullable Instant getExpectedEndAt() {
        return expectedEndAt;
    }

    public @Nullable BigDecimal getLostHours() {
        return lostHours;
    }

    public DowntimeReason getReason() {
        return reason;
    }

    public @Nullable String getNote() {
        return note;
    }

    public @Nullable Instant getCancelledAt() {
        return cancelledAt;
    }

    public @Nullable UUID getCancelledBy() {
        return cancelledBy;
    }

    public @Nullable String getCancelReason() {
        return cancelReason;
    }
}
