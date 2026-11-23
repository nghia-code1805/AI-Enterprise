package vn.mep.platform.internal.persistence;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Từ chối khởi động khi ứng dụng kết nối database bằng role bỏ qua được Row-Level Security (ADR 0004, 0011): role
 * {@code superuser} hoặc có {@code BYPASSRLS} thì mọi policy cách ly tenant vô hiệu mà không có lỗi nào báo ra. Cấu
 * hình nhầm {@code MEP_DB_USER} thành {@code postgres} là cách dễ nhất để mất cách ly, nên kiểm ngay lúc dựng context.
 * <p>
 * Chạy ở mọi profile (api và worker) và qua {@link SmartInitializingSingleton}: sau khi mọi bean singleton đã dựng
 * xong nhưng trước khi context hoàn tất, nên máy chủ web chưa nhận request nào khi guard còn chưa qua. Chỉ kiểm role
 * của kết nối ứng dụng; kết nối Flyway chạy bằng {@code mep_owner} riêng và không đi qua bean này.
 * <p>
 * {@code pg_roles} không chịu RLS nên không cần tenant, cũng không cần transaction.
 */
@Component
final class DatabaseRoleGuard implements SmartInitializingSingleton {

    private static final String CHECK_CURRENT_ROLE =
            "select rolname, rolsuper or rolbypassrls as bypasses_rls from pg_roles where rolname = current_user";

    private final JdbcClient jdbc;

    DatabaseRoleGuard(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void afterSingletonsInstantiated() {
        verify();
    }

    /**
     * Kiểm role của kết nối hiện tại.
     *
     * @throws IllegalStateException khi role là superuser hoặc có {@code BYPASSRLS}
     */
    public void verify() {
        CurrentRole role = jdbc.sql(CHECK_CURRENT_ROLE)
                .query((rs, rowNum) -> new CurrentRole(rs.getString("rolname"), rs.getBoolean("bypasses_rls")))
                .single();
        if (role.bypassesRls()) {
            throw new IllegalStateException(
                    "Role database '%s' là superuser hoặc có BYPASSRLS: Row-Level Security bị bỏ qua, từ chối khởi động (ADR 0011)."
                            .formatted(role.name()));
        }
    }

    private record CurrentRole(String name, boolean bypassesRls) {}
}
