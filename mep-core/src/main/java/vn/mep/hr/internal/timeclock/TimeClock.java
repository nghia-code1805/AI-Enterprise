package vn.mep.hr.internal.timeclock;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Máy chấm công, ánh xạ {@code hr.time_clock}. Mã không đổi sau khi tạo; không xóa. */
@Entity
@Table(schema = "hr", name = "time_clock")
@AuditTrail
public class TimeClock extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "location", length = 200)
    private @Nullable String location;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private TimeClockStatus status = TimeClockStatus.ACTIVE;

    /** SHA-256 của khóa máy; khóa không lưu ở đâu. */
    @AuditRedacted
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "key_hash", length = 64)
    private @Nullable String keyHash;

    @Column(name = "key_issued_at")
    private @Nullable Instant keyIssuedAt;

    /** Ba cột sau do {@code hr.accept_time_punches} ghi khi máy gửi lượt quẹt. */
    @Column(name = "last_received_at", insertable = false, updatable = false)
    private @Nullable Instant lastReceivedAt;

    @Column(name = "rejected_punches", nullable = false, insertable = false, updatable = false)
    private long rejectedPunches;

    @Column(name = "last_rejected_at", insertable = false, updatable = false)
    private @Nullable Instant lastRejectedAt;

    /** Dành cho JPA. */
    protected TimeClock() {
        this.code = "";
        this.name = "";
    }

    TimeClock(String code, String name, @Nullable String location) {
        this.code = code;
        this.name = name;
        this.location = location;
    }

    void change(String newName, @Nullable String newLocation, TimeClockStatus newStatus) {
        this.name = newName;
        this.location = newLocation;
        this.status = newStatus;
    }

    /** Khóa mới thay khóa cũ ngay. */
    void issueKey(String newKeyHash, Instant now) {
        this.keyHash = newKeyHash;
        this.keyIssuedAt = now;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public @Nullable String getLocation() {
        return location;
    }

    public TimeClockStatus getStatus() {
        return status;
    }

    public @Nullable Instant getKeyIssuedAt() {
        return keyIssuedAt;
    }

    public @Nullable Instant getLastReceivedAt() {
        return lastReceivedAt;
    }

    public long getRejectedPunches() {
        return rejectedPunches;
    }

    public @Nullable Instant getLastRejectedAt() {
        return lastRejectedAt;
    }
}
