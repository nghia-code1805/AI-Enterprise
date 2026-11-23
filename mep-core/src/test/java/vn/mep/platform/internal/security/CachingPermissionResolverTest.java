package vn.mep.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import vn.mep.platform.kernel.PermissionGrant;

class CachingPermissionResolverTest {

    private static final UUID TENANT_A = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID TENANT_B = UUID.fromString("0193a000-0000-7000-8000-00000000000b");
    private static final UUID USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    private static final UUID OTHER_USER = UUID.fromString("0193a000-0000-7000-8000-0000000000a2");
    private static final Duration TTL = Duration.ofSeconds(60);

    private static final PermissionGrant READ = new PermissionGrant("sales.order:read", null);
    private static final PermissionGrant CREATE = new PermissionGrant("sales.order:create", null);
    private static final PermissionGrant APPROVE = new PermissionGrant("sales.order:approve", null);

    private final CountingResolver delegate = new CountingResolver();
    private final FakeTicker ticker = new FakeTicker();
    private final CachingPermissionResolver resolver = new CachingPermissionResolver(delegate, TTL, ticker);

    @Test
    void cachesPerTenantAndUser() {
        delegate.grant(TENANT_A, USER, READ);

        Set<PermissionGrant> first = resolver.grantsOf(TENANT_A, USER);
        Set<PermissionGrant> second = resolver.grantsOf(TENANT_A, USER);

        assertThat(first).containsExactly(READ);
        assertThat(second).isEqualTo(first);
        assertThat(delegate.calls()).isEqualTo(1);
    }

    @Test
    void differentTenantsDoNotShareEntries() {
        delegate.grant(TENANT_A, USER, READ);
        delegate.grant(TENANT_B, USER, CREATE);

        Set<PermissionGrant> inA = resolver.grantsOf(TENANT_A, USER);
        Set<PermissionGrant> inB = resolver.grantsOf(TENANT_B, USER);

        assertThat(inA).containsExactly(READ);
        assertThat(inB).containsExactly(CREATE);
        assertThat(delegate.calls()).isEqualTo(2);
    }

    @Test
    void differentUsersDoNotShareEntries() {
        delegate.grant(TENANT_A, USER, READ);
        delegate.grant(TENANT_A, OTHER_USER, APPROVE);

        Set<PermissionGrant> ofUser = resolver.grantsOf(TENANT_A, USER);
        Set<PermissionGrant> ofOtherUser = resolver.grantsOf(TENANT_A, OTHER_USER);

        assertThat(ofUser).containsExactly(READ);
        assertThat(ofOtherUser).containsExactly(APPROVE);
        assertThat(delegate.calls()).isEqualTo(2);
    }

    @Test
    void reloadsAfterTtl() {
        delegate.grant(TENANT_A, USER, READ);
        assertThat(resolver.grantsOf(TENANT_A, USER)).containsExactly(READ);

        delegate.grant(TENANT_A, USER, READ, CREATE);
        ticker.advance(TTL.minusMillis(1));
        assertThat(resolver.grantsOf(TENANT_A, USER))
                .as("chưa hết hạn: vẫn bản cũ")
                .containsExactly(READ);
        assertThat(delegate.calls()).isEqualTo(1);

        ticker.advance(Duration.ofMillis(2));
        assertThat(resolver.grantsOf(TENANT_A, USER)).as("hết hạn: nạp lại").containsExactlyInAnyOrder(READ, CREATE);
        assertThat(delegate.calls()).isEqualTo(2);
    }

    @Test
    void failedLoadIsNotCached() {
        delegate.failNextCall();

        assertThatThrownBy(() -> resolver.grantsOf(TENANT_A, USER)).isInstanceOf(IllegalStateException.class);
        delegate.grant(TENANT_A, USER, READ);

        assertThat(resolver.grantsOf(TENANT_A, USER)).containsExactly(READ);
        assertThat(delegate.calls()).isEqualTo(2);
    }

    /** Nguồn quyền giả: đếm số lần được gọi, quyền đổi được giữa các lần gọi. */
    private static final class CountingResolver implements PermissionResolver {

        private record Key(UUID tenantId, UUID userId) {}

        private final Map<Key, Set<PermissionGrant>> grants = new HashMap<>();
        private final AtomicInteger calls = new AtomicInteger();
        private boolean failNext;

        void grant(UUID tenantId, UUID userId, PermissionGrant... permissions) {
            grants.put(new Key(tenantId, userId), Set.of(permissions));
        }

        void failNextCall() {
            failNext = true;
        }

        int calls() {
            return calls.get();
        }

        @Override
        public Set<PermissionGrant> grantsOf(UUID tenantId, UUID userId) {
            calls.incrementAndGet();
            if (failNext) {
                failNext = false;
                throw new IllegalStateException("nguồn quyền tạm thời không đọc được");
            }
            return grants.getOrDefault(new Key(tenantId, userId), Set.of());
        }
    }

    /** Đồng hồ đo khoảng thời gian chạy bằng tay, thay cho đồng hồ hệ thống của Caffeine. */
    private static final class FakeTicker implements Ticker {

        private long nanos;

        void advance(Duration duration) {
            nanos += duration.toNanos();
        }

        @Override
        public long read() {
            return nanos;
        }
    }
}
