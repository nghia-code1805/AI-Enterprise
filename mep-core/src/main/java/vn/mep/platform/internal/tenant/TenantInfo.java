package vn.mep.platform.internal.tenant;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.TenantContext;

/** Thông tin hiển thị của tenant hiện tại (tên doanh nghiệp cho {@code GET /api/me}); chỉ đọc dòng của chính tenant (RLS). */
@Service
public class TenantInfo {

    private final TenantRepository tenants;

    TenantInfo(TenantRepository tenants) {
        this.tenants = tenants;
    }

    /** Tên doanh nghiệp của tenant của {@link TenantContext} hiện tại, {@code null} khi không có dòng. */
    @Transactional(readOnly = true)
    public @Nullable String currentName() {
        return tenants.findById(TenantContext.requireTenantId())
                .map(Tenant::getName)
                .orElse(null);
    }
}
