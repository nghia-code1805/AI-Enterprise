package vn.mep.platform.internal.iam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Hồ sơ người dùng ở lõi, ánh xạ {@code plt.app_user}: {@code id} là claim {@code sub} của tài khoản Keycloak (không
 * sinh mới, ADR 0020). Tài khoản chưa có hồ sơ hoặc ở trạng thái {@link AppUserStatus#DISABLED} thì không có quyền nào.
 */
@Entity
@Table(schema = "plt", name = "app_user")
@AuditTrail
public class AppUser extends TenantEntity {

    @Column(name = "display_name", nullable = false, length = 200)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private AppUserStatus status;

    /** Dành cho JPA. */
    protected AppUser() {
        this.displayName = "";
        this.status = AppUserStatus.ACTIVE;
    }

    /** Hồ sơ mới đang hoạt động cho tài khoản có {@code subject} (claim {@code sub}). */
    public AppUser(UUID subject, String displayName) {
        assignId(subject);
        this.displayName = Objects.requireNonNull(displayName, "displayName");
        this.status = AppUserStatus.ACTIVE;
    }

    public String getDisplayName() {
        return displayName;
    }

    public AppUserStatus getStatus() {
        return status;
    }

    public void rename(String newDisplayName) {
        this.displayName = Objects.requireNonNull(newDisplayName, "newDisplayName");
    }

    public void changeStatus(AppUserStatus newStatus) {
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
