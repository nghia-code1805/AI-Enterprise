package vn.mep.platform.internal.iam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Một quyền thuộc một vai trò, ánh xạ {@code plt.role_permission}. Liên kết là thực thể riêng (không phải collection của
 * {@link Role}) để mỗi lần gán hoặc gỡ quyền để lại đúng một dòng nhật ký ({@code @AuditTrail} không bắt collection sở hữu).
 */
@Entity
@Table(schema = "plt", name = "role_permission")
@AuditTrail
public class RolePermission extends TenantEntity {

    @Column(name = "role_id", nullable = false, updatable = false)
    private UUID roleId;

    @Column(name = "permission_id", nullable = false, updatable = false)
    private UUID permissionId;

    /** Dành cho JPA. */
    protected RolePermission() {
        this.roleId = new UUID(0, 0);
        this.permissionId = new UUID(0, 0);
    }

    public RolePermission(UUID roleId, UUID permissionId) {
        this.roleId = Objects.requireNonNull(roleId, "roleId");
        this.permissionId = Objects.requireNonNull(permissionId, "permissionId");
    }

    public UUID getRoleId() {
        return roleId;
    }

    public UUID getPermissionId() {
        return permissionId;
    }
}
