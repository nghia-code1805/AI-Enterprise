package vn.mep.platform.internal.security;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Nạp quyền của một người dùng từ bảng {@code plt} (ADR 0020):
 * {@code app_user → user_role → role_permission → permission}. Mỗi lần giao vai trò cho ra một
 * {@link PermissionGrant} cho từng quyền của vai trò, kèm {@code org_unit_id} của lần giao ({@code null} là toàn tenant).
 * <p>
 * Người dùng chưa có dòng ở {@code plt.app_user} hoặc ở trạng thái {@code DISABLED} thì không có quyền nào: đây là chỗ
 * lõi chặn người đã nghỉ việc trong vòng thời gian giữ cache quyền, sớm hơn hiệu lực khóa tài khoản ở Keycloak (tới
 * 330 giây, mục 10.5).
 * <p>
 * Quyền trên số liệu của cả doanh nghiệp ({@code plt.permission.whole_tenant}, ADR 0074) giao kèm một đơn vị thì bị bỏ qua: chặn ở đây
 * nên mọi API, menu và hàng chờ duyệt cùng theo một luật.
 * <p>
 * Chạy trong một transaction chỉ đọc do lớp này tự mở: {@link PermissionResolver#grantsOf} được gọi ngoài transaction,
 * mà {@code app.tenant_id} do transaction đặt ({@code TenantSessionJpaDialect}), nên không có transaction thì RLS cho
 * 0 dòng và người dùng mất hết quyền mà không báo lỗi. Điều kiện {@code tenant_id} viết tường minh cạnh RLS.
 */
final class DatabasePermissionResolver implements PermissionResolver {

    private static final String SQL = """
            select p.code, ur.org_unit_id
            from plt.app_user u
            join plt.user_role ur on ur.tenant_id = u.tenant_id and ur.user_id = u.id
            join plt.role_permission rp on rp.tenant_id = ur.tenant_id and rp.role_id = ur.role_id
            join plt.permission p on p.id = rp.permission_id
            where u.tenant_id = :tenantId and u.id = :userId and u.status = 'ACTIVE'
              and not (p.whole_tenant and ur.org_unit_id is not null)
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    DatabasePermissionResolver(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setReadOnly(true);
    }

    @Override
    public Set<PermissionGrant> grantsOf(UUID tenantId, UUID userId) {
        Set<PermissionGrant> grants = tx.execute(status -> new HashSet<>(jdbc.sql(SQL)
                .param("tenantId", tenantId)
                .param("userId", userId)
                .query((rs, rowNum) ->
                        new PermissionGrant(rs.getString("code"), orgUnitOf(rs.getObject("org_unit_id"))))
                .list()));
        return grants == null ? Set.of() : Set.copyOf(grants);
    }

    private static @Nullable UUID orgUnitOf(@Nullable Object value) {
        return value == null ? null : (UUID) value;
    }
}
