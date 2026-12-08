package vn.mep.platform.internal.tenant;

import java.sql.SQLException;
import java.time.Clock;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đăng ký tenant và đổi trạng thái của nó bằng các hàm {@code SECURITY DEFINER} ({@code plt.register_tenant},
 * {@code plt.set_tenant_status}, ADR 0021): đứng ngoài mọi tenant nên không đi qua JPA và RLS. Không kiểm quyền ở đây:
 * người gọi là {@link TenantOperatorService} (quyền {@code operator.*}) hoặc {@link DevTenantSeeder}.
 * <p>
 * Mỗi lời gọi là một câu lệnh tự commit, không cần transaction của tenant. Người ghi là {@link TenantContext#SYSTEM_USER_ID},
 * bên vận hành thật ghi ở {@code plt.tenant_event.actor}.
 */
@Component
class TenantRegistry {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String NO_DATA_FOUND = "P0002";

    private final JdbcClient jdbc;
    private final Clock clock;

    TenantRegistry(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Đăng ký tenant {@code id} (ACTIVE, chưa khởi tạo).
     *
     * @throws BusinessException {@link TenantErrorCode#TENANT_CODE_TAKEN} khi mã (hoặc id) đã có
     */
    UUID register(
            UUID id,
            String code,
            String name,
            String planCode,
            @Nullable UUID adminUserId,
            @Nullable String adminName,
            String actor) {
        try {
            return jdbc.sql("""
                            select plt.register_tenant(:id, :code, :name, :plan, cast(:adminId as uuid),
                                cast(:adminName as text), :actor, :eventId, :by, :now)
                            """)
                    .param("id", id)
                    .param("code", code)
                    .param("name", name)
                    .param("plan", planCode)
                    .param("adminId", adminUserId)
                    .param("adminName", adminName)
                    .param("actor", actor)
                    .param("eventId", Ids.newId())
                    .param("by", TenantContext.SYSTEM_USER_ID)
                    .param("now", java.sql.Timestamp.from(clock.instant()))
                    .query(UUID.class)
                    .single();
        } catch (DataAccessException e) {
            if (UNIQUE_VIOLATION.equals(sqlState(e))) {
                throw new BusinessException(
                        TenantErrorCode.TENANT_CODE_TAKEN, "Mã doanh nghiệp \"" + code + "\" đã được đăng ký");
            }
            throw e;
        }
    }

    /**
     * Đặt trạng thái của tenant.
     *
     * @return {@code true} nếu trạng thái đã đổi, {@code false} nếu tenant đã ở trạng thái đó
     * @throws BusinessException {@link CommonErrorCode#NOT_FOUND} khi không có tenant
     */
    boolean setStatus(UUID id, TenantStatus status, @Nullable String reason, String actor) {
        try {
            Integer changed = jdbc.sql("""
                            select plt.set_tenant_status(:id, :status, cast(:reason as text), :actor, :eventId, :by, :now)
                            """)
                    .param("id", id)
                    .param("status", status.name())
                    .param("reason", reason)
                    .param("actor", actor)
                    .param("eventId", Ids.newId())
                    .param("by", TenantContext.SYSTEM_USER_ID)
                    .param("now", java.sql.Timestamp.from(clock.instant()))
                    .query(Integer.class)
                    .single();
            return changed != null && changed == 1;
        } catch (DataAccessException e) {
            if (NO_DATA_FOUND.equals(sqlState(e))) {
                throw new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy doanh nghiệp " + id);
            }
            throw e;
        }
    }

    /** SQLState của lỗi database đầu tiên trong chuỗi nguyên nhân, {@code null} nếu không có. */
    private static @Nullable String sqlState(Throwable thrown) {
        for (Throwable current = thrown; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
