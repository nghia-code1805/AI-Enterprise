package vn.mep.platform.internal.approval;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Một cấp duyệt của {@link ApprovalFlow}, ánh xạ {@code plt.approval_flow_level}: người duyệt cấp {@code levelNo} phải đang
 * giữ vai trò {@code roleId} ở phạm vi đơn vị của chứng từ. Giữ {@code flowId} là cột thường (không quan hệ) để luồng không
 * có collection sở hữu mà nhật ký thay đổi từ chối; mỗi cấp một dòng nhật ký.
 */
@Entity
@Table(schema = "plt", name = "approval_flow_level")
@AuditTrail
public class ApprovalFlowLevel extends TenantEntity {

    @Column(name = "flow_id", nullable = false, updatable = false)
    private UUID flowId;

    @Column(name = "level_no", nullable = false, updatable = false)
    private int levelNo;

    @Column(name = "role_id", nullable = false)
    private UUID roleId;

    /** Dành cho JPA. */
    protected ApprovalFlowLevel() {
        this.flowId = new UUID(0L, 0L);
        this.roleId = new UUID(0L, 0L);
    }

    public ApprovalFlowLevel(UUID flowId, int levelNo, UUID roleId) {
        this.flowId = Objects.requireNonNull(flowId, "flowId");
        this.levelNo = levelNo;
        this.roleId = Objects.requireNonNull(roleId, "roleId");
    }

    public UUID getFlowId() {
        return flowId;
    }

    public int getLevelNo() {
        return levelNo;
    }

    public UUID getRoleId() {
        return roleId;
    }

    public void changeRole(UUID newRoleId) {
        this.roleId = Objects.requireNonNull(newRoleId, "newRoleId");
    }
}
