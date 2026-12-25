package vn.mep.platform.internal.persistence;

import java.util.List;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Từ chối khởi động khi ứng dụng kết nối database bằng role bỏ qua được Row-Level Security (ADR 0004, 0011, 0016). Có hai
 * cách bỏ qua:
 * <ul>
 *   <li>role là {@code superuser} hoặc có {@code BYPASSRLS}: mọi policy cách ly tenant vô hiệu mà không có lỗi nào báo
 *       ra. Cấu hình nhầm {@code MEP_DB_USER} thành {@code postgres} là cách dễ nhất để mất cách ly;
 *   <li>role là thành viên (trực tiếp hoặc gián tiếp) của một role như vậy, ví dụ {@code mep_cross_tenant}, role
 *       {@code BYPASSRLS} làm chủ các hàm {@code SECURITY DEFINER} đa tenant: thành viên thừa hưởng quyền hoặc
 *       {@code SET ROLE} sang nó là vượt được cách ly. Kiểm theo {@code pg_has_role(…, 'MEMBER')} nên không phân biệt
 *       tùy chọn {@code INHERIT}/{@code SET} của lần cấp: chỉ cần có quan hệ thành viên là bị từ chối.
 * </ul>
 * Kiểm ngay lúc dựng context vì hai lỗi cấu hình này không tự lộ ra.
 * <p>
 * Chạy ở mọi profile (api và worker) và qua {@link SmartInitializingSingleton}: sau khi mọi bean singleton đã dựng
 * xong nhưng trước khi context hoàn tất, nên máy chủ web chưa nhận request nào khi guard còn chưa qua. Chỉ kiểm role
 * của kết nối ứng dụng; kết nối Flyway chạy bằng {@code mep_owner} riêng (thành viên hợp lệ của
 * {@code mep_cross_tenant}, chỉ để {@code SET ROLE} khi migration tạo hàm đa tenant) và không đi qua bean này.
 * <p>
 * {@code pg_roles} không chịu RLS nên không cần tenant, cũng không cần transaction.
 */
@Component
final class DatabaseRoleGuard implements SmartInitializingSingleton {

    private static final String CHECK_CURRENT_ROLE =
            "select rolname, rolsuper or rolbypassrls as bypasses_rls from pg_roles where rolname = current_user";

    /**
     * Các role superuser hoặc {@code BYPASSRLS} mà role hiện tại là thành viên trực tiếp hoặc gián tiếp (không tính chính
     * nó, đã kiểm ở {@link #CHECK_CURRENT_ROLE}).
     */
    private static final String FIND_BYPASS_ROLES_MEMBER_OF = "select r.rolname from pg_roles r"
            + " where (r.rolsuper or r.rolbypassrls) and r.rolname <> current_user"
            + " and pg_has_role(current_user, r.oid, 'MEMBER') order by r.rolname";

    private final JdbcClient jdbc;
    private final String poolName;

    @Autowired
    DatabaseRoleGuard(JdbcClient jdbc) {
        this(jdbc, "mep-app");
    }

    /** @param poolName tên pool, chỉ để thông báo lỗi chỉ đúng chỗ cần sửa cấu hình */
    DatabaseRoleGuard(JdbcClient jdbc, String poolName) {
        this.jdbc = jdbc;
        this.poolName = poolName;
    }

    @Override
    public void afterSingletonsInstantiated() {
        verify();
    }

    /**
     * Kiểm role của kết nối hiện tại.
     *
     * @throws RoleBypassesRlsException khi role là superuser, có {@code BYPASSRLS}, hoặc là thành viên của role như vậy
     */
    public void verify() {
        CurrentRole role = jdbc.sql(CHECK_CURRENT_ROLE)
                .query((rs, rowNum) -> new CurrentRole(rs.getString("rolname"), rs.getBoolean("bypasses_rls")))
                .single();
        if (role.bypassesRls()) {
            throw new RoleBypassesRlsException(
                    "Role database '%s' của pool %s là superuser hoặc có BYPASSRLS: Row-Level Security bị bỏ qua, từ chối khởi động (ADR 0011)."
                            .formatted(role.name(), poolName));
        }
        List<String> inherited =
                jdbc.sql(FIND_BYPASS_ROLES_MEMBER_OF).query(String.class).list();
        if (!inherited.isEmpty()) {
            throw new RoleBypassesRlsException(
                    "Role database '%s' của pool %s là thành viên của role bỏ qua Row-Level Security %s: thừa hưởng quyền hoặc SET ROLE sang đó là vượt cách ly tenant, từ chối khởi động (ADR 0016)."
                            .formatted(role.name(), poolName, quoted(inherited)));
        }
    }

    private static String quoted(List<String> names) {
        return names.stream().map(name -> "'" + name + "'").toList().toString();
    }

    private record CurrentRole(String name, boolean bypassesRls) {}
}
