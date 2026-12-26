package vn.mep.manufacturing.internal.station;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Trạm xưởng (XU-1), ánh xạ {@code mfg.station}: một trung tâm công việc, một tài khoản. */
@Entity
@Table(schema = "mfg", name = "station")
@AuditTrail
public class Station extends TenantEntity {

    /** @param userId tài khoản đăng nhập của trạm ({@code plt.app_user}) */
    public record Values(String name, UUID workCenterId, UUID userId, StationStatus status) {}

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code = "";

    @Column(name = "name", nullable = false, length = 200)
    private String name = "";

    @Column(name = "work_center_id", nullable = false)
    private UUID workCenterId = new UUID(0, 0);

    @Column(name = "user_id", nullable = false)
    private UUID userId = new UUID(0, 0);

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private StationStatus status = StationStatus.ACTIVE;

    protected Station() {}

    Station(String code, Values values) {
        this.code = code;
        change(values);
    }

    final void change(Values values) {
        this.name = values.name();
        this.workCenterId = values.workCenterId();
        this.userId = values.userId();
        this.status = values.status();
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public UUID getWorkCenterId() {
        return workCenterId;
    }

    public UUID getUserId() {
        return userId;
    }

    public StationStatus getStatus() {
        return status;
    }
}
