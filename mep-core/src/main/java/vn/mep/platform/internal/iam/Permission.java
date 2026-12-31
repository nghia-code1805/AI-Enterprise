package vn.mep.platform.internal.iam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * Một dòng của danh mục quyền {@code plt.permission} (bảng global, ADR 0020): chỉ đọc. Không có {@code tenant_id}, không
 * {@code version} và không nhật ký tạo/sửa, nên không kế thừa {@code TenantEntity}; ứng dụng không ghi bảng này (thêm quyền
 * là việc của migration, {@code mep_app} chỉ có {@code select}).
 */
@Entity
@Immutable
@Table(schema = "plt", name = "permission")
public class Permission {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "code", nullable = false, updatable = false)
    private String code;

    @Column(name = "module", nullable = false, updatable = false)
    private String module;

    @Column(name = "feature", nullable = false, updatable = false)
    private String feature;

    @Column(name = "action", nullable = false, updatable = false)
    private String action;

    @Column(name = "sensitive", nullable = false, updatable = false)
    private boolean sensitive;

    @Column(name = "requires_mfa", nullable = false, updatable = false)
    private boolean requiresMfa;

    @Column(name = "whole_tenant", nullable = false, updatable = false)
    private boolean wholeTenant;

    @Column(name = "description", nullable = false, updatable = false)
    private String description;

    /** Dành cho JPA. */
    protected Permission() {
        this.id = new UUID(0, 0);
        this.code = "";
        this.module = "";
        this.feature = "";
        this.action = "";
        this.description = "";
    }

    public UUID getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public String getModule() {
        return module;
    }

    public String getFeature() {
        return feature;
    }

    public String getAction() {
        return action;
    }

    public boolean isSensitive() {
        return sensitive;
    }

    /** Quyền chỉ dùng được sau khi đăng nhập hai lớp (ADR 0023). */
    public boolean isRequiresMfa() {
        return requiresMfa;
    }

    /** Quyền chỉ có hiệu lực khi vai trò được giao ở toàn doanh nghiệp (ADR 0074). */
    public boolean isWholeTenant() {
        return wholeTenant;
    }

    public String getDescription() {
        return description;
    }
}
