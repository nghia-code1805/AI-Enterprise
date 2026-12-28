package vn.mep.platform.internal.iam;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.TenantContext;

/**
 * Ba luật của người quản trị doanh nghiệp (ADR 0020, mục "Cập nhật 2026-12-28"): người dùng, vai trò, luồng duyệt và cài đặt chung
 * là của cả doanh nghiệp nên quyền ghi chúng phải được giao ở toàn doanh nghiệp; không ai tự nâng quyền cho mình khi còn người khác
 * làm được việc đó; và luôn phải còn ít nhất một người quản trị đang hoạt động.
 * <p>
 * Gọi trong transaction của service, dưới {@code TenantContext} của doanh nghiệp.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class AdminGuard {

    private static final String ASSIGN = "platform.user-role:create";

    /** Đủ để tìm một người và giao vai trò cho họ: mất quyền nào trong ba quyền này cũng không tự gỡ được. */
    private static final Set<String> ADMINISTRATOR = Set.of("platform.user:read", "platform.role:read", ASSIGN);

    private final JdbcClient jdbc;

    AdminGuard(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Người gọi phải giữ {@code permission} ở toàn doanh nghiệp; giữ ở một đơn vị thì chỉ xem được.
     *
     * @throws BusinessException {@code FORBIDDEN}
     */
    public void requireWholeTenant(String permission) {
        boolean whole = CurrentUser.require().grants().stream()
                .anyMatch(grant -> grant.permission().equals(permission) && grant.orgUnitId() == null);
        if (!whole) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN,
                    "Việc quản trị này áp cho cả doanh nghiệp, còn quyền của bạn chỉ được giao ở một đơn vị.");
        }
    }

    /**
     * Làm {@code change} rồi kiểm doanh nghiệp vẫn còn người quản trị. Doanh nghiệp vốn chưa có người quản trị nào thì không chặn.
     * Các thay đổi loại này của một doanh nghiệp xếp hàng tới hết transaction, để hai người thu hồi của nhau cùng lúc không cùng lọt.
     *
     * @param change phải đã ghi xuống database khi trả về
     * @throws BusinessException {@code LAST_ADMIN}
     */
    public <T> T keepAnAdministrator(Supplier<T> change) {
        lock();
        boolean before = hasAdministrator();
        T result = change.get();
        if (before && !hasAdministrator()) {
            throw new BusinessException(
                    AccessErrorCode.LAST_ADMIN,
                    "Sau thay đổi này doanh nghiệp không còn ai xem được người dùng và giao được vai trò. Hãy giao vai trò quản"
                            + " trị cho một người khác trước.");
        }
        return result;
    }

    /** Khóa việc giao vai trò của doanh nghiệp tới hết transaction. */
    void lock() {
        jdbc.sql("select pg_advisory_xact_lock(hashtext('plt.user_role'), hashtext(cast(:tenant as text)))")
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }

    /** Không tự giao vai trò cho mình khi còn người khác giao được. */
    void refuseSelfAssignment(UUID userId) {
        if (userId.equals(CurrentUser.require().userId()) && someoneElseHolds(ASSIGN)) {
            throw new BusinessException(
                    AccessErrorCode.SELF_GRANT,
                    "Bạn không tự giao vai trò cho mình được; hãy nhờ một quản trị viên khác.");
        }
    }

    /** Không thêm quyền vào vai trò mình đang giữ khi còn người khác sửa được vai trò. */
    void refuseSelfUpgrade(UUID roleId, Set<String> currentCodes, Set<String> wantedCodes) {
        if (!currentCodes.containsAll(wantedCodes)
                && holdsRole(CurrentUser.require().userId(), roleId)
                && someoneElseHolds("platform.role:update")) {
            throw new BusinessException(
                    AccessErrorCode.SELF_GRANT,
                    "Bạn đang giữ vai trò này nên không tự thêm quyền cho nó được; hãy nhờ một quản trị viên khác.");
        }
    }

    private boolean holdsRole(UUID userId, UUID roleId) {
        return jdbc.sql("select exists (select 1 from plt.user_role where user_id = :user and role_id = :role)")
                .param("user", userId)
                .param("role", roleId)
                .query(Boolean.class)
                .single();
    }

    private boolean someoneElseHolds(String permission) {
        UUID me = CurrentUser.require().userId();
        return holdersOf(Set.of(permission)).stream().anyMatch(holder -> !holder.equals(me));
    }

    private boolean hasAdministrator() {
        return !holdersOf(ADMINISTRATOR).isEmpty();
    }

    /** Người đang hoạt động giữ đủ các quyền ở toàn doanh nghiệp. */
    private List<UUID> holdersOf(Set<String> permissions) {
        return jdbc.sql("""
                        select u.id
                          from plt.app_user u
                          join plt.user_role ur on ur.tenant_id = u.tenant_id and ur.user_id = u.id and ur.org_unit_id is null
                          join plt.role_permission rp on rp.tenant_id = ur.tenant_id and rp.role_id = ur.role_id
                          join plt.permission p on p.id = rp.permission_id
                         where u.status = 'ACTIVE' and p.code in (:codes)
                         group by u.id
                        having count(distinct p.code) = :wanted
                        """)
                .param("codes", permissions)
                .param("wanted", permissions.size())
                .query(UUID.class)
                .list();
    }
}
