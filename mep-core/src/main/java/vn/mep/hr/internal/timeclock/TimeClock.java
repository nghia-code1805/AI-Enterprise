package vn.mep.hr.internal.timeclock;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;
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
}
