package vn.mep.manufacturing.internal.station;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.TenantEntity;

/** Phiên của một công nhân ở trạm, ánh xạ {@code mfg.station_session}; id do trạm sinh. Không ghi nhật ký thay đổi: mỗi lần bấm đều đổi. */
@Entity
@Table(schema = "mfg", name = "station_session")
public class StationSession extends TenantEntity {

    /** Không bấm gì chừng này thì phiên hết. */
    static final Duration IDLE = Duration.ofMinutes(3);

    @Column(name = "station_id", nullable = false, updatable = false)
    private UUID stationId = new UUID(0, 0);

    @Column(name = "employee_id", nullable = false, updatable = false)
    private UUID employeeId = new UUID(0, 0);

    @Column(name = "pin_change_required", nullable = false)
    private boolean pinChangeRequired;

    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt = Instant.EPOCH;

    @Column(name = "last_used_at", nullable = false)
    private Instant lastUsedAt = Instant.EPOCH;

    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    protected StationSession() {}

    StationSession(UUID id, UUID stationId, UUID employeeId, boolean pinChangeRequired, Instant now) {
        assignId(id);
        this.stationId = stationId;
        this.employeeId = employeeId;
        this.pinChangeRequired = pinChangeRequired;
        this.openedAt = now;
        this.lastUsedAt = now;
    }

    boolean openAt(Instant now) {
        return closedAt == null && now.isBefore(expiresAt());
    }

    void touch(Instant now) {
        this.lastUsedAt = now;
    }

    void pinChanged() {
        this.pinChangeRequired = false;
    }

    void close(Instant now) {
        this.closedAt = now;
    }

    /** Lúc phiên hết nếu không bấm gì thêm. */
    public Instant expiresAt() {
        return lastUsedAt.plus(IDLE);
    }

    public UUID getStationId() {
        return stationId;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public boolean isPinChangeRequired() {
        return pinChangeRequired;
    }
}
