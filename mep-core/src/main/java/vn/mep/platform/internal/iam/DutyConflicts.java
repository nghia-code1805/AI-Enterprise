package vn.mep.platform.internal.iam;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.Ids;

/**
 * Tính và ghi nhận xung đột tách nhiệm (mục 10.3, ADR 0020) bằng SQL trong transaction của {@link AccessService}: tập quyền
 * hiệu lực của một người (mọi lần giao vai trò, bỏ qua phạm vi đơn vị: xung đột theo quyền, thận trọng hơn theo phạm vi),
 * các cặp {@link DutyPairs} mà tập đó làm xung đột và những cặp đã có ngoại lệ còn hiệu lực. Chỉ gọi trong transaction đang
 * chạy dưới {@code TenantContext} của tenant (RLS lọc theo tenant).
 * <p>
 * Ngoại lệ ({@code plt.duty_exception}) còn hiệu lực khi lần giao vai trò đã làm phát sinh nó ({@code user_role_id}) còn tồn
 * tại: thu hồi lần giao đó thì ngoại lệ hết tác dụng nhưng dòng vẫn ở lại cho kiểm toán.
 */
@Component
class DutyConflicts {

    private final JdbcClient jdbc;
    private final Clock clock;

    DutyConflicts(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Mã quyền của một vai trò. */
    Set<String> codesOfRole(UUID roleId) {
        return new HashSet<>(
                jdbc.sql("""
                        select p.code from plt.role_permission rp
                        join plt.permission p on p.id = rp.permission_id
                        where rp.role_id = :role
                        """).param("role", roleId).query(String.class).list());
    }

    /** Quyền hiệu lực của một người từ mọi lần giao vai trò. */
    Set<String> effectiveCodes(UUID userId) {
        return new HashSet<>(
                jdbc.sql(EFFECTIVE).param("user", userId).query(String.class).list());
    }

    /** Quyền hiệu lực của một người nếu bỏ các lần giao vai trò {@code excludedRoleId}. */
    Set<String> effectiveCodesWithout(UUID userId, UUID excludedRoleId) {
        return new HashSet<>(jdbc.sql(EFFECTIVE + " and ur.role_id <> :excluded")
                .param("user", userId)
                .param("excluded", excludedRoleId)
                .query(String.class)
                .list());
    }

    /** Người đang giữ vai trò (không trùng). */
    List<UUID> holdersOf(UUID roleId) {
        return jdbc.sql("select distinct user_id from plt.user_role where role_id = :role")
                .param("role", roleId)
                .query(UUID.class)
                .list();
    }

    /** Số người đang giữ từng vai trò; vai trò chưa ai giữ thì không có trong kết quả. */
    Map<UUID, Integer> holderCounts(Collection<UUID> roleIds) {
        Map<UUID, Integer> counts = new HashMap<>();
        if (!roleIds.isEmpty()) {
            jdbc.sql("select role_id, count(distinct user_id) as holders from plt.user_role where role_id in (:roles)"
                            + " group by role_id")
                    .param("roles", roleIds)
                    .query(rs -> {
                        counts.put(rs.getObject("role_id", UUID.class), rs.getInt("holders"));
                    });
        }
        return counts;
    }

    /** Lần giao vai trò {@code roleId} của {@code userId} (một lần bất kỳ) để gắn ngoại lệ vào. */
    UUID anyAssignment(UUID userId, UUID roleId) {
        return jdbc.sql("select id from plt.user_role where user_id = :user and role_id = :role limit 1")
                .param("user", userId)
                .param("role", roleId)
                .query(UUID.class)
                .single();
    }

    /** Các cặp mà {@code codes} làm xung đột và chưa có ngoại lệ còn hiệu lực cho {@code userId}. */
    List<DutyPair> unexcused(UUID userId, Set<String> codes) {
        return DutyPairs.conflictsOf(codes).stream()
                .filter(pair -> !hasValidException(userId, pair))
                .toList();
    }

    private boolean hasValidException(UUID userId, DutyPair pair) {
        Long count = jdbc.sql("""
                        select count(*) from plt.duty_exception de
                        where de.user_id = :user and de.pair_code = :pair
                          and exists (select 1 from plt.user_role ur where ur.id = de.user_role_id)
                        """)
                .param("user", userId)
                .param("pair", pair.code())
                .query(Long.class)
                .single();
        return count > 0;
    }

    /** Ghi ngoại lệ cho từng cặp: lý do và người xác nhận, gắn với lần giao vai trò làm phát sinh cặp. */
    void record(UUID tenantId, UUID userId, UUID userRoleId, List<DutyPair> pairs, String reason, UUID approver) {
        Timestamp now = Timestamp.from(clock.instant());
        for (DutyPair pair : pairs) {
            jdbc.sql("""
                            insert into plt.duty_exception (id, tenant_id, user_id, user_role_id, pair_code, reason,
                                approved_by, approved_at, created_at, created_by)
                            values (:id, :tenant, :user, :userRole, :pair, :reason, :approver, :now, :now, :approver)
                            """)
                    .param("id", Ids.newId())
                    .param("tenant", tenantId)
                    .param("user", userId)
                    .param("userRole", userRoleId)
                    .param("pair", pair.code())
                    .param("reason", reason)
                    .param("approver", approver)
                    .param("now", now)
                    .update();
        }
    }

    private static final String EFFECTIVE = """
            select distinct p.code from plt.user_role ur
            join plt.role_permission rp on rp.tenant_id = ur.tenant_id and rp.role_id = ur.role_id
            join plt.permission p on p.id = rp.permission_id
            where ur.user_id = :user""";
}
