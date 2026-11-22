package vn.mep.testsupport;

import java.util.UUID;
import java.util.function.Supplier;
import vn.mep.platform.kernel.TenantContext;

/**
 * Hai tenant và hai người dùng cố định cho test cách ly, cùng hàm chạy một đoạn code dưới tenant đó.
 * Giá trị là UUID v7 giả (tiền tố {@code 0193a000-…-7000}) để dễ nhận ra trong log và trong bảng.
 */
public final class TenantFixtures {

    public static final UUID TENANT_A = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    public static final UUID TENANT_B = UUID.fromString("0193a000-0000-7000-8000-00000000000b");
    public static final UUID USER_A = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    public static final UUID USER_B = UUID.fromString("0193a000-0000-7000-8000-0000000000b1");

    private TenantFixtures() {}

    /** Chạy {@code action} dưới tenant đã cho; người dùng là {@link #USER_A}/{@link #USER_B} theo tenant, còn lại là hệ thống. */
    public static <T> T asTenant(UUID tenantId, Supplier<T> action) {
        return TenantContext.callAs(tenantId, userOf(tenantId), action);
    }

    /** Như {@link #asTenant} cho đoạn code không trả giá trị. */
    public static void runAsTenant(UUID tenantId, Runnable action) {
        TenantContext.runAs(tenantId, userOf(tenantId), action);
    }

    private static UUID userOf(UUID tenantId) {
        if (TENANT_A.equals(tenantId)) {
            return USER_A;
        }
        if (TENANT_B.equals(tenantId)) {
            return USER_B;
        }
        return TenantContext.SYSTEM_USER_ID;
    }
}
