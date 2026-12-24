package vn.mep.manufacturing.internal.mrp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.TenantEntity;

/** Một lần chạy MRP theo yêu cầu, ánh xạ {@code mfg.mrp_run} (ADR 0053). Mỗi doanh nghiệp tối đa một lần {@code REQUESTED}. */
@Entity
@Table(schema = "mfg", name = "mrp_run")
public class MrpRun extends TenantEntity {

    @Column(name = "from_date", nullable = false, updatable = false)
    private LocalDate fromDate;

    @Column(name = "to_date", nullable = false, updatable = false)
    private LocalDate toDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MrpRunStatus status;

    @Column(name = "finished_at")
    private @Nullable Instant finishedAt;

    /** Dành cho JPA. */
    protected MrpRun() {
        this.fromDate = LocalDate.EPOCH;
        this.toDate = LocalDate.EPOCH;
        this.status = MrpRunStatus.REQUESTED;
    }

    MrpRun(LocalDate fromDate, LocalDate toDate) {
        this.fromDate = Objects.requireNonNull(fromDate, "fromDate");
        this.toDate = Objects.requireNonNull(toDate, "toDate");
        this.status = MrpRunStatus.REQUESTED;
    }

    void finish(MrpRunStatus result, Instant at) {
        this.status = result;
        this.finishedAt = at;
    }

    public LocalDate getFromDate() {
        return fromDate;
    }

    public LocalDate getToDate() {
        return toDate;
    }

    public MrpRunStatus getStatus() {
        return status;
    }

    public @Nullable Instant getFinishedAt() {
        return finishedAt;
    }
}
