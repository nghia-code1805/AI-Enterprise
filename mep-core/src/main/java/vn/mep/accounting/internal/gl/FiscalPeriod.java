package vn.mep.accounting.internal.gl;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Kỳ kế toán, ánh xạ {@code acc.fiscal_period}: một tháng dương lịch của năm tài chính (= năm dương lịch, ADR 0032). Năm, tháng và
 * khoảng ngày không đổi sau khi tạo; chỉ trạng thái đổi, qua {@link #close} và {@link #reopen}. Nhật ký thay đổi giữ lịch sử mọi
 * lần khóa và mở lại (kèm lý do).
 */
@Entity
@Table(schema = "acc", name = "fiscal_period")
@AuditTrail
public class FiscalPeriod extends TenantEntity {

    @Column(name = "fiscal_year", nullable = false, updatable = false)
    private int fiscalYear;

    @Column(name = "period_no", nullable = false, updatable = false)
    private int periodNo;

    @Column(name = "start_date", nullable = false, updatable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false, updatable = false)
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private FiscalPeriodStatus status;

    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    @Column(name = "closed_by")
    private @Nullable UUID closedBy;

    @Column(name = "reopen_reason")
    private @Nullable String reopenReason;

    /** Dành cho JPA. */
    protected FiscalPeriod() {
        this.startDate = LocalDate.EPOCH;
        this.endDate = LocalDate.EPOCH;
        this.status = FiscalPeriodStatus.OPEN;
    }

    /** Kỳ đang mở của tháng {@code periodNo} (1–12) năm {@code fiscalYear}. */
    FiscalPeriod(int fiscalYear, int periodNo) {
        this.fiscalYear = fiscalYear;
        this.periodNo = periodNo;
        this.startDate = LocalDate.of(fiscalYear, periodNo, 1);
        this.endDate = startDate.withDayOfMonth(startDate.lengthOfMonth());
        this.status = FiscalPeriodStatus.OPEN;
    }

    public int getFiscalYear() {
        return fiscalYear;
    }

    public int getPeriodNo() {
        return periodNo;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public FiscalPeriodStatus getStatus() {
        return status;
    }

    public @Nullable Instant getClosedAt() {
        return closedAt;
    }

    public @Nullable UUID getClosedBy() {
        return closedBy;
    }

    public @Nullable String getReopenReason() {
        return reopenReason;
    }

    /** Tên kỳ cho thông điệp: {@code 03/2026}. */
    public String label() {
        return String.format("%02d/%d", periodNo, fiscalYear);
    }

    void close(UUID by, Instant at) {
        this.status = FiscalPeriodStatus.CLOSED;
        this.closedBy = Objects.requireNonNull(by, "by");
        this.closedAt = Objects.requireNonNull(at, "at");
    }

    void reopen(String reason) {
        this.status = FiscalPeriodStatus.OPEN;
        this.reopenReason = Objects.requireNonNull(reason, "reason");
    }
}
