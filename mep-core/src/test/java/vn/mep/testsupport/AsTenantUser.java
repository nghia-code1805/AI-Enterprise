package vn.mep.testsupport;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.TenantContext;

/**
 * Chạy một đoạn code dưới tenant và người dùng có quyền cho trước (cả {@code SecurityContext} lẫn {@code TenantContext}), và
 * chạy SQL thuần bằng một role của database dưới một tenant, cho test dịch vụ và RLS. Mỗi lần gọi tự dọn
 * {@code SecurityContext}. Người dùng mới mỗi lần trừ khi truyền {@code user}.
 */
public final class AsTenantUser {

    private AsTenantUser() {}

    public static <T> T call(UUID tenant, Supplier<T> action, String... permissions) {
        UUID user = UUID.randomUUID();
        return withPrincipal(
                TestPrincipals.user(tenant, user, permissions), () -> TenantContext.callAs(tenant, user, action::get));
    }

    /** Như {@link #call} nhưng dưới người dùng {@code user} cho trước: test cần cùng một người làm hai việc (tạo rồi tự duyệt). */
    public static <T> T callAsUser(UUID tenant, UUID user, Supplier<T> action, String... permissions) {
        return withPrincipal(
                TestPrincipals.user(tenant, user, permissions), () -> TenantContext.callAs(tenant, user, action::get));
    }

    public static void run(UUID tenant, Runnable action, String... permissions) {
        call(
                tenant,
                () -> {
                    action.run();
                    return null;
                },
                permissions);
    }

    private static <T> T withPrincipal(MepAuthenticationToken principal, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(principal);
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** SQLState của câu lệnh chạy bằng {@code role} dưới {@code tenant} ({@code "OK"} nếu thành công); transaction luôn rollback. */
    public static String sqlState(String role, UUID tenant, String sql) {
        return MepPostgres.jdbcAs(role).execute((Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (var setTenant = connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (var statement = connection.createStatement()) {
                    statement.execute(sql);
                    return "OK";
                }
            } catch (SQLException e) {
                return e.getSQLState();
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        });
    }

    /** Giá trị đếm của câu {@code select count(*)} chạy bằng {@code role} dưới {@code tenant}. */
    public static long count(String role, UUID tenant, String sql) {
        return MepPostgres.jdbcAs(role).execute((Connection connection) -> {
            connection.setAutoCommit(false);
            try {
                try (var setTenant = connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (var statement = connection.createStatement();
                        var rows = statement.executeQuery(sql)) {
                    rows.next();
                    return rows.getLong(1);
                }
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        });
    }
}
