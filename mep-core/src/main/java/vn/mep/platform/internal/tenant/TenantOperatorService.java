package vn.mep.platform.internal.tenant;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.Ids;

/**
 * Việc của bên vận hành SaaS trên sổ tenant: đăng ký tenant mới, tạm ngưng và mở lại (ADR 0021). Người gọi phải là client
 * dịch vụ (token không mang tenant) giữ quyền {@code operator.tenant:create} hoặc {@code operator.tenant:update} khai ở
 * {@code mep.security.service-clients}. Các mã {@code operator.*} không có trong {@code plt.permission} nên người dùng của
 * tenant không giữ được; kiểm {@link ServiceClient} thêm một lần ở đây như lớp phòng thủ thứ hai.
 * <p>
 * Không {@code @Transactional}: đứng ngoài mọi tenant, mỗi lời gọi hàm {@code SECURITY DEFINER} là một câu lệnh tự commit.
 */
@Service
public class TenantOperatorService {

    /** Gói thuê bao mặc định khi bên vận hành không nêu. */
    public static final String DEFAULT_PLAN = "STANDARD";

    private final TenantRegistry registry;
    private final TenantStatusChecker statusChecker;

    TenantOperatorService(TenantRegistry registry, TenantStatusChecker statusChecker) {
        this.registry = registry;
        this.statusChecker = statusChecker;
    }

    /**
     * Đăng ký tenant mới ACTIVE; worker khởi tạo nó ở lần chạy kế (vai trò mẫu và, nếu có, quản trị viên đầu tiên).
     *
     * @param adminUserId {@code sub} của tài khoản Keycloak (đã mang {@code tenant_id} của tenant này) sẽ là Quản trị doanh
     *                    nghiệp đầu tiên; cùng {@code adminName} hoặc cùng {@code null}
     * @return id của tenant mới
     */
    @PreAuthorize("hasAuthority('operator.tenant:create')")
    public UUID register(
            String code,
            String name,
            @Nullable String planCode,
            @Nullable UUID adminUserId,
            @Nullable String adminName) {
        String actor = requireOperator();
        if ((adminUserId == null) != (adminName == null)) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Quản trị viên đầu tiên cần cả userId lẫn tên hiển thị, hoặc không có cả hai",
                    List.of(new FieldViolation("adminDisplayName", "Phải đi cùng adminUserId (và ngược lại)")));
        }
        return registry.register(
                Ids.newId(), code, name, planCode == null ? DEFAULT_PLAN : planCode, adminUserId, adminName, actor);
    }

    /** Tạm ngưng tenant: mọi request của người dùng tenant đó bị từ chối {@code MEP-PLT-TENANT-INACTIVE}. */
    @PreAuthorize("hasAuthority('operator.tenant:update')")
    public boolean suspend(UUID tenantId, String reason) {
        String actor = requireOperator();
        boolean changed = registry.setStatus(tenantId, TenantStatus.SUSPENDED, reason, actor);
        statusChecker.invalidate(tenantId);
        return changed;
    }

    /** Mở lại tenant đang tạm ngưng. */
    @PreAuthorize("hasAuthority('operator.tenant:update')")
    public boolean reactivate(UUID tenantId) {
        String actor = requireOperator();
        boolean changed = registry.setStatus(tenantId, TenantStatus.ACTIVE, null, actor);
        statusChecker.invalidate(tenantId);
        return changed;
    }

    /** Tên client dịch vụ đang gọi; principal khác (người dùng của tenant) là bị từ chối. */
    private static String requireOperator() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof ServiceClient client) {
            return client.clientId();
        }
        throw new AccessDeniedException("Chỉ client dịch vụ của bên vận hành được quản lý sổ tenant");
    }
}
