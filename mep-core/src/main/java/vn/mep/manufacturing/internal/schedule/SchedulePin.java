package vn.mep.manufacturing.internal.schedule;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Giờ bắt đầu do người lập lịch ghim cho một công đoạn (LX-4), ánh xạ {@code mfg.schedule_pin}. */
@Entity
@Table(schema = "mfg", name = "schedule_pin")
@AuditTrail
public class SchedulePin extends TenantEntity {

    @Column(name = "production_order_operation_id", nullable = false, updatable = false)
    private UUID operationId = new UUID(0, 0);

    @Column(name = "start_at", nullable = false)
    private Instant startAt = Instant.EPOCH;

    /** Dành cho JPA. */
    protected SchedulePin() {}

    SchedulePin(UUID operationId) {
        this.operationId = operationId;
    }

    void change(Instant newValue) {
        this.startAt = newValue;
    }

    public UUID getOperationId() {
        return operationId;
    }

    public Instant getStartAt() {
        return startAt;
    }

    /** Số lần đặt ({@code ETag}): 1 là lần đầu, 0 dành cho nơi chưa đặt. */
    long revision() {
        Long version = getVersion();
        return version == null ? 1 : version + 1;
    }
}
