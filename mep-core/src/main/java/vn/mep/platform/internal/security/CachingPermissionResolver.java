package vn.mep.platform.internal.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Bọc một {@link PermissionResolver} bằng cache để mỗi request không phải nạp lại quyền của người dùng (ADR 0013).
 * Khóa là cặp {@code (tenantId, userId)}: cùng một {@code sub} ở hai tenant là hai mục riêng, không dùng chung quyền.
 * Mục hết hạn sau {@code ttl} kể từ lúc nạp ({@code expireAfterWrite}), nên đổi quyền có hiệu lực chậm nhất sau
 * khoảng này (mặc định {@code mep.security.permission-cache-ttl} = 60 giây); tối đa {@value #MAX_ENTRIES} mục.
 * Lần nạp lỗi không được nhớ: lần gọi sau nạp lại.
 * <p>
 * {@link Ticker} đo <b>khoảng thời gian</b> chứ không phải giờ hệ thống nên bean dùng {@link Ticker#systemTicker()}
 * (đồng hồ đơn điệu); test truyền ticker giả để tiến thời gian mà không chờ.
 */
final class CachingPermissionResolver implements PermissionResolver {

    /** Số mục tối đa; quá thì Caffeine loại bớt mục ít dùng. */
    static final long MAX_ENTRIES = 10_000;

    private final PermissionResolver delegate;
    private final Cache<Key, Set<PermissionGrant>> cache;

    CachingPermissionResolver(PermissionResolver delegate, Duration ttl, Ticker ticker) {
        this.delegate = delegate;
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(ttl)
                .maximumSize(MAX_ENTRIES)
                .ticker(ticker)
                .build();
    }

    @Override
    public Set<PermissionGrant> grantsOf(UUID tenantId, UUID userId) {
        return cache.get(new Key(tenantId, userId), key -> Set.copyOf(delegate.grantsOf(key.tenantId(), key.userId())));
    }

    private record Key(UUID tenantId, UUID userId) {}
}
