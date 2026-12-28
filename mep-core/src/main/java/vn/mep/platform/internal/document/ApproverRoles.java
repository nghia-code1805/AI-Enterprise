package vn.mep.platform.internal.document;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Vai trò mà một người đang giữ, để xét cấp duyệt (ADR 0022). Một chỗ dùng chung cho lúc bấm duyệt, hàng chờ và nút duyệt; hồ sơ
 * không còn {@code ACTIVE} thì không giữ vai trò nào. Vai trò giao ở một đơn vị có hiệu lực ở đơn vị đó và mọi cấp dưới, như quyền
 * (ADR 0074, TK-214).
 */
@Component
public class ApproverRoles {

    private final JdbcClient jdbc;
    private final OrgUnitDirectory orgUnits;

    ApproverRoles(JdbcClient jdbc, OrgUnitDirectory orgUnits) {
        this.jdbc = jdbc;
        this.orgUnits = orgUnits;
    }

    /** Một lần giao vai trò; đơn vị null là cả doanh nghiệp. */
    private record Assignment(UUID roleId, @Nullable UUID orgUnitId) {}

    /** Mỗi vai trò đang giữ và nơi vai trò đó có hiệu lực. */
    public record Held(Map<UUID, DataScope> scopeByRole) {

        public Held {
            scopeByRole = Map.copyOf(scopeByRole);
        }

        /** Giữ vai trò ở cả doanh nghiệp, ở đơn vị của chứng từ hoặc ở một cấp trên của đơn vị đó. */
        public boolean holds(UUID roleId, UUID orgUnitId) {
            DataScope scope = scopeByRole.get(roleId);
            return scope != null && scope.contains(orgUnitId);
        }
    }

    /** Gọi trong transaction của tenant. */
    public Held heldBy(UUID userId) {
        List<Assignment> assignments = jdbc.sql("""
                        select ur.role_id, ur.org_unit_id from plt.user_role ur
                        join plt.app_user u on u.tenant_id = ur.tenant_id and u.id = ur.user_id
                        where ur.user_id = :user and u.status = 'ACTIVE'
                        """)
                .param("user", userId)
                .query((rs, row) ->
                        new Assignment(rs.getObject("role_id", UUID.class), rs.getObject("org_unit_id", UUID.class)))
                .list();
        Set<UUID> roots = assignments.stream()
                .map(Assignment::orgUnitId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, Set<UUID>> within = roots.isEmpty() ? Map.of() : orgUnits.withDescendants(roots);
        Map<UUID, DataScope> scopeByRole = new HashMap<>();
        for (Assignment assignment : assignments) {
            UUID unit = assignment.orgUnitId();
            DataScope added = unit == null ? DataScope.ALL : new DataScope(within.getOrDefault(unit, Set.of(unit)));
            scopeByRole.merge(assignment.roleId(), added, ApproverRoles::union);
        }
        return new Held(scopeByRole);
    }

    private static DataScope union(DataScope one, DataScope other) {
        Set<UUID> first = one.units();
        Set<UUID> second = other.units();
        if (first == null || second == null) {
            return DataScope.ALL;
        }
        Set<UUID> both = new HashSet<>(first);
        both.addAll(second);
        return new DataScope(both);
    }
}
