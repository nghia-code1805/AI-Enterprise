package vn.mep.manufacturing.internal.workcenter;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Ngày riêng của một trung tâm công việc (TK-82), ánh xạ {@code mfg.work_center_day}: thay cả lịch chung của ngày đó. */
@Entity
@Table(schema = "mfg", name = "work_center_day")
@AuditTrail
public class WorkCenterDay extends TenantEntity {

    @Column(name = "work_center_id", nullable = false, updatable = false)
    private UUID workCenterId = new UUID(0, 0);

    @Column(name = "work_date", nullable = false, updatable = false)
    private LocalDate workDate = LocalDate.EPOCH;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "shift_ids", nullable = false, columnDefinition = "uuid[]")
    private UUID[] shiftIds = new UUID[0];

    @Column(name = "note", length = 500)
    private @Nullable String note;

    protected WorkCenterDay() {}

    WorkCenterDay(UUID workCenterId, LocalDate workDate) {
        this.workCenterId = workCenterId;
        this.workDate = workDate;
    }

    void change(List<UUID> newShiftIds, @Nullable String newNote) {
        this.shiftIds = newShiftIds.toArray(UUID[]::new);
        this.note = newNote;
    }

    public UUID getWorkCenterId() {
        return workCenterId;
    }

    public LocalDate getWorkDate() {
        return workDate;
    }

    /** Ca của ngày này; rỗng là nghỉ. */
    public List<UUID> getShiftIds() {
        return List.of(shiftIds);
    }

    public @Nullable String getNote() {
        return note;
    }

    /** Số lần khai ({@code ETag}): 1 là lần khai đầu, 0 dành cho ngày chưa khai. */
    long revision() {
        Long version = getVersion();
        return version == null ? 1 : version + 1;
    }
}
