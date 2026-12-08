package vn.mep.platform.internal.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Doanh nghiệp thuê, ánh xạ {@code plt.tenant}: {@code id} chính là {@code tenant_id}, nên tenant chỉ đọc được dòng của
 * mình (RLS). Dòng được <b>tạo</b> và đổi trạng thái bằng hàm {@code SECURITY DEFINER} ({@link TenantRegistry}), không
 * bằng JPA; JPA chỉ đọc và đánh dấu đã khởi tạo ({@link #markProvisioned}) dưới phạm vi của chính tenant.
 */
@Entity
@Table(schema = "plt", name = "tenant")
@AuditTrail
public class Tenant extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, updatable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, updatable = false)
    private TenantStatus status;

    @Column(name = "plan_code", nullable = false, updatable = false, length = 50)
    private String planCode;

    @Column(name = "initial_admin_id", updatable = false)
    private @Nullable UUID initialAdminId;

    @Column(name = "initial_admin_name", updatable = false, length = 200)
    private @Nullable String initialAdminName;

    @Column(name = "provisioned_at")
    private @Nullable Instant provisionedAt;

    /** Dành cho JPA. */
    protected Tenant() {
        this.code = "";
        this.name = "";
        this.status = TenantStatus.ACTIVE;
        this.planCode = "";
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public TenantStatus getStatus() {
        return status;
    }

    public String getPlanCode() {
        return planCode;
    }

    public @Nullable UUID getInitialAdminId() {
        return initialAdminId;
    }

    public @Nullable String getInitialAdminName() {
        return initialAdminName;
    }

    public @Nullable Instant getProvisionedAt() {
        return provisionedAt;
    }

    /** Đánh dấu worker đã khởi tạo xong tenant. */
    void markProvisioned(Instant at) {
        this.provisionedAt = at;
    }
}
