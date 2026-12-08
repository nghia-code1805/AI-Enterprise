package vn.mep.platform.internal.tenant;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Dòng {@code plt.tenant} của tenant hiện tại (RLS: một tenant chỉ thấy dòng của chính mình). */
public interface TenantRepository extends JpaRepository<Tenant, UUID> {}
