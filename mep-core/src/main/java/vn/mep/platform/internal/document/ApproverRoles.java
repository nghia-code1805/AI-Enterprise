package vn.mep.platform.internal.document;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Vai trò mà một người đang giữ, để xét cấp duyệt (ADR 0022). Một chỗ dùng chung cho lúc bấm duyệt, hàng chờ và nút duyệt; hồ sơ
 * không còn {@code ACTIVE} thì không giữ vai trò nào.
 */
@Component
public class ApproverRoles {

    private final JdbcClient jdbc;

    ApproverRoles(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Một lần giao vai trò; đơn vị null là cả doanh nghiệp. */
    record Assignment(UUID roleId, @Nullable UUID orgUnitId) {}

    /** Các vai trò đang giữ. */
    public record Held(Set<Assignment> assignments) {

        public Held {
            assignments = Set.copyOf(assignments);
        }

        /** Giữ vai trò ở cả doanh nghiệp hoặc đúng đơn vị của chứng từ. */
        public boolean holds(UUID roleId, UUID orgUnitId) {
            return assignments.contains(new Assignment(roleId, null))
                    || assignments.contains(new Assignment(roleId, orgUnitId));
        }
    }

    /** Gọi trong transaction của tenant. */
    public Held heldBy(UUID userId) {
        return new Held(new HashSet<>(jdbc.sql("""
                        select ur.role_id, ur.org_unit_id from plt.user_role ur
                        join plt.app_user u on u.tenant_id = ur.tenant_id and u.id = ur.user_id
                        where ur.user_id = :user and u.status = 'ACTIVE'
                        """)
                .param("user", userId)
                .query((rs, row) ->
                        new Assignment(rs.getObject("role_id", UUID.class), rs.getObject("org_unit_id", UUID.class)))
                .list()));
    }
}
