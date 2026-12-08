package vn.mep.platform.internal.iam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Một lần giao vai trò cho người dùng, ánh xạ {@code plt.user_role}, kèm phạm vi dữ liệu (mục 10.1): {@code orgUnitId} là
 * id của {@code md.org_unit} (không khóa ngoại chéo schema), {@code null} là toàn tenant (ADR 0020).
 */
@Entity
@Table(schema = "plt", name = "user_role")
@AuditTrail
public class UserRole extends TenantEntity {

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "role_id", nullable = false, updatable = false)
    private UUID roleId;

    @Column(name = "org_unit_id", updatable = false)
    private @Nullable UUID orgUnitId;

    /** Dành cho JPA. */
    protected UserRole() {
        this.userId = new UUID(0, 0);
        this.roleId = new UUID(0, 0);
    }

    public UserRole(UUID userId, UUID roleId, @Nullable UUID orgUnitId) {
        this.userId = Objects.requireNonNull(userId, "userId");
        this.roleId = Objects.requireNonNull(roleId, "roleId");
        this.orgUnitId = orgUnitId;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getRoleId() {
        return roleId;
    }

    public @Nullable UUID getOrgUnitId() {
        return orgUnitId;
    }
}
