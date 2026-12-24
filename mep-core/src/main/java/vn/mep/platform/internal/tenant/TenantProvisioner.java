package vn.mep.platform.internal.tenant;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.approval.DefaultApprovalFlows;
import vn.mep.platform.internal.iam.AppUser;
import vn.mep.platform.internal.iam.AppUserRepository;
import vn.mep.platform.internal.iam.DefaultRoleProvisioner;
import vn.mep.platform.internal.iam.DefaultRoleTemplates;
import vn.mep.platform.internal.iam.Role;
import vn.mep.platform.internal.iam.RoleRepository;
import vn.mep.platform.internal.iam.UserRole;
import vn.mep.platform.internal.iam.UserRoleRepository;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.platform.kernel.TenantInitializer;

/**
 * Khởi tạo tenant hiện tại (ADR 0021): mười hai vai trò mẫu, luồng duyệt mẫu của đơn bán và báo giá
 * ({@link DefaultApprovalFlows}), hồ sơ và vai trò Quản trị doanh nghiệp (toàn tenant) cho quản
 * trị viên đầu tiên nếu bên vận hành đã nêu, dữ liệu mặc định của từng module ({@link TenantInitializer}, ADR 0035), rồi đặt
 * {@code provisioned_at}. Chạy trong <b>một</b> transaction của tenant:
 * lỗi giữa chừng thì không có gì được ghi và job thử lại ở lần sau; chạy lại trên tenant đã khởi tạo không làm gì.
 * <p>
 * Do job của worker gọi dưới {@code WorkerScope.callInTenant}, không có người dùng nên không {@code @PreAuthorize}; không có
 * endpoint nào gọi nó.
 */
@Service
public class TenantProvisioner {

    private final TenantRepository tenants;
    private final DefaultRoleProvisioner defaultRoles;
    private final DefaultApprovalFlows defaultFlows;
    private final List<TenantInitializer> initializers;
    private final AppUserRepository users;
    private final RoleRepository roles;
    private final UserRoleRepository userRoles;
    private final Clock clock;

    TenantProvisioner(
            TenantRepository tenants,
            DefaultRoleProvisioner defaultRoles,
            DefaultApprovalFlows defaultFlows,
            List<TenantInitializer> initializers,
            AppUserRepository users,
            RoleRepository roles,
            UserRoleRepository userRoles,
            Clock clock) {
        this.tenants = tenants;
        this.defaultRoles = defaultRoles;
        this.defaultFlows = defaultFlows;
        this.initializers = initializers;
        this.users = users;
        this.roles = roles;
        this.userRoles = userRoles;
        this.clock = clock;
    }

    /**
     * Khởi tạo tenant của {@code TenantContext} hiện tại.
     *
     * @return {@code true} nếu lần gọi này đã khởi tạo, {@code false} nếu tenant đã khởi tạo từ trước
     */
    @Transactional
    public boolean provisionCurrentTenant() {
        UUID tenantId = TenantContext.requireTenantId();
        Tenant tenant = tenants.findById(tenantId)
                .orElseThrow(() -> new IllegalStateException("Tenant " + tenantId + " chưa có dòng plt.tenant"));
        if (tenant.getProvisionedAt() != null) {
            return false;
        }
        defaultRoles.provision();
        defaultFlows.provision();
        UUID adminId = tenant.getInitialAdminId();
        String adminName = tenant.getInitialAdminName();
        if (adminId != null && adminName != null) {
            if (!users.existsById(adminId)) {
                users.saveAndFlush(new AppUser(adminId, adminName));
            }
            Role adminRole = roles.findByName(DefaultRoleTemplates.ENTERPRISE_ADMIN)
                    .orElseThrow(() ->
                            new IllegalStateException("Thiếu vai trò mẫu " + DefaultRoleTemplates.ENTERPRISE_ADMIN));
            boolean assigned = userRoles.findByUserId(adminId).stream()
                    .anyMatch(a -> a.getRoleId().equals(adminRole.requireId()) && a.getOrgUnitId() == null);
            if (!assigned) {
                userRoles.saveAndFlush(new UserRole(adminId, adminRole.requireId(), null));
            }
        }
        initializers.forEach(TenantInitializer::initializeCurrentTenant);
        tenant.markProvisioned(clock.instant());
        tenants.saveAndFlush(tenant);
        return true;
    }
}
