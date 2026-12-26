package vn.mep.manufacturing.internal.schedule;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.TenantEntity;

/** Một lần xếp lịch theo yêu cầu, ánh xạ {@code mfg.schedule_run} (ADR 0065). Mỗi doanh nghiệp tối đa một lần {@code REQUESTED}. */
@Entity
@Table(schema = "mfg", name = "schedule_run")
public class ScheduleRun extends TenantEntity {

    /**
     * Số tổng hợp, giữ lại cả khi kết quả đã bị lần sau thay.
     *
     * @param unscheduledCount lệnh còn công đoạn không có giờ
     */
    record Summary(
            int orderCount,
            int lateCount,
            int unscheduledCount,
            @Nullable UUID bottleneckWorkCenterId,
            @Nullable Long bottleneckWaitMinutes) {}

    @Column(name = "base_at", nullable = false, updatable = false)
    private Instant baseAt = Instant.EPOCH;

    @Column(name = "until_date", nullable = false, updatable = false)
    private LocalDate untilDate = LocalDate.EPOCH;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ScheduleRunStatus status = ScheduleRunStatus.REQUESTED;

    @Column(name = "finished_at")
    private @Nullable Instant finishedAt;

    @Column(name = "order_count", nullable = false)
    private int orderCount;

    @Column(name = "late_count", nullable = false)
    private int lateCount;

    @Column(name = "unscheduled_count", nullable = false)
    private int unscheduledCount;

    @Column(name = "bottleneck_work_center_id")
    private @Nullable UUID bottleneckWorkCenterId;

    @Column(name = "bottleneck_wait_minutes")
    private @Nullable Long bottleneckWaitMinutes;

    /** Dành cho JPA. */
    protected ScheduleRun() {}

    ScheduleRun(Instant baseAt, LocalDate untilDate) {
        this.baseAt = baseAt;
        this.untilDate = untilDate;
    }

    void done(Summary summary, Instant at) {
        this.status = ScheduleRunStatus.DONE;
        this.finishedAt = at;
        this.orderCount = summary.orderCount();
        this.lateCount = summary.lateCount();
        this.unscheduledCount = summary.unscheduledCount();
        this.bottleneckWorkCenterId = summary.bottleneckWorkCenterId();
        this.bottleneckWaitMinutes = summary.bottleneckWaitMinutes();
    }

    void fail(Instant at) {
        this.status = ScheduleRunStatus.FAILED;
        this.finishedAt = at;
    }

    /** Giờ gốc, tròn phút: lúc yêu cầu, nên worker chạy lại vẫn ra cùng một lịch. */
    public Instant getBaseAt() {
        return baseAt;
    }

    public LocalDate getUntilDate() {
        return untilDate;
    }

    public ScheduleRunStatus getStatus() {
        return status;
    }

    public @Nullable Instant getFinishedAt() {
        return finishedAt;
    }

    public int getOrderCount() {
        return orderCount;
    }

    public int getLateCount() {
        return lateCount;
    }

    public int getUnscheduledCount() {
        return unscheduledCount;
    }

    public @Nullable UUID getBottleneckWorkCenterId() {
        return bottleneckWorkCenterId;
    }

    public @Nullable Long getBottleneckWaitMinutes() {
        return bottleneckWaitMinutes;
    }
}
