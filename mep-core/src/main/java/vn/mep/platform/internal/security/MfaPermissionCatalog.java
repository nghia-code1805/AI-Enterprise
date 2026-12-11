package vn.mep.platform.internal.security;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Các mã quyền đòi đăng nhập hai lớp ({@code plt.permission.requires_mfa}, ADR 0023). Danh mục quyền là bảng global
 * (không {@code tenant_id}, không RLS) nên đọc được ngoài transaction và ngoài {@code TenantContext}; giữ trong cache
 * cùng thời hạn với cache quyền vì danh mục chỉ đổi bằng migration.
 * <p>
 * Lần nạp lỗi (database không với tới) ném ra ngoài chứ không rơi về "không quyền nào cần MFA": thất bại theo hướng đóng.
 */
class MfaPermissionCatalog {

    private static final String SQL = "select code from plt.permission where requires_mfa";
    private static final Object KEY = new Object();

    private final LoadingCache<Object, Set<String>> cache;

    MfaPermissionCatalog(JdbcClient jdbc, Duration ttl, Ticker ticker) {
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(ttl)
                .maximumSize(1)
                .ticker(ticker)
                .build(key -> Set.copyOf(
                        new HashSet<>(jdbc.sql(SQL).query(String.class).list())));
    }

    /** Quyền này đòi đăng nhập hai lớp. */
    boolean requiresMfa(String permission) {
        Set<String> codes = cache.get(KEY);
        return codes != null && codes.contains(permission);
    }
}
