package vn.mep.platform.internal.tenant;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tenant của người dùng có đang hoạt động không (ADR 0021), hỏi ở mỗi request của {@code TenantContextFilter}.
 * <p>
 * Chỉ trạng thái {@code ACTIVE} được nhớ, trong {@code mep.tenant.status-cache-ttl} (mặc định 30 giây): tạm ngưng có hiệu
 * lực chậm nhất bằng chừng đó ở bản api khác với bản đã xử lý lệnh ({@link #invalidate} xóa cache của bản đó ngay). Tenant
 * không có dòng hoặc {@code SUSPENDED} không được nhớ nên tenant vừa đăng ký dùng được ngay và tenant vừa mở lại không phải
 * chờ.
 * <p>
 * Đọc dưới {@code TenantContext} của tenant đó trong transaction chỉ đọc riêng (ngoài transaction của request, vì filter
 * chạy trước mọi transaction), nên RLS cho thấy đúng dòng của tenant.
 */
@Component
public class TenantStatusChecker {

    private final Cache<UUID, Boolean> active;
    private final JdbcClient jdbc;
    private final TransactionTemplate readOnly;

    TenantStatusChecker(
            JdbcClient jdbc,
            PlatformTransactionManager transactionManager,
            @Value("${mep.tenant.status-cache-ttl:PT30S}") Duration ttl) {
        this.jdbc = jdbc;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.active =
                Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(10_000).build();
    }

    /** {@code true} khi {@code tenantId} có dòng {@code ACTIVE}; gọi dưới {@code TenantContext} của chính tenant này. */
    public boolean isActive(UUID tenantId) {
        if (Boolean.TRUE.equals(active.getIfPresent(tenantId))) {
            return true;
        }
        @Nullable
        String status = readOnly.execute(txStatus -> jdbc.sql("select status from plt.tenant where id = :id")
                .param("id", tenantId)
                .query(String.class)
                .optional()
                .orElse(""));
        boolean isActive = TenantStatus.ACTIVE.name().equals(status);
        if (isActive) {
            active.put(tenantId, Boolean.TRUE);
        }
        return isActive;
    }

    /** Quên trạng thái đã nhớ của một tenant (sau khi đổi trạng thái ở chính bản này). */
    public void invalidate(UUID tenantId) {
        active.invalidate(tenantId);
    }

    /** Quên mọi trạng thái đã nhớ (test). */
    public void invalidateAll() {
        active.invalidateAll();
    }
}
