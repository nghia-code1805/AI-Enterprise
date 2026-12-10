package vn.mep.platform.internal.account;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đọc hàng đợi và đổi trạng thái yêu cầu tài khoản bằng các hàm {@code SECURITY DEFINER} ({@code plt.list_open_account_requests},
 * {@code plt.claim_account_request}, {@code plt.complete_account_request}, {@code plt.reject_account_request},
 * {@code plt.list_account_requests_to_provision}; ADR 0024): đứng ngoài mọi tenant nên không đi qua JPA và RLS. Không kiểm quyền
 * ở đây: người gọi là {@link AccountRequestOperatorService} (quyền {@code operator.*}) hoặc {@link AccountProvisioningJob}.
 * <p>
 * Mỗi lời gọi là một câu lệnh tự commit. Người ghi là {@link TenantContext#SYSTEM_USER_ID}; bên vận hành thật ghi ở
 * {@code claimed_by}.
 */
@Component
class AccountRequestRegistry {

    /** Một yêu cầu đã DONE chờ tạo hồ sơ: id yêu cầu và tenant của nó. */
    record ProvisionTarget(UUID requestId, UUID tenantId) {}

    private static final String NO_DATA_FOUND = "P0002";
    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";

    private final JdbcClient jdbc;
    private final Clock clock;

    AccountRequestRegistry(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Tối đa {@code batch} (1..100) yêu cầu còn mở theo thứ tự gửi; {@code status} null: cả PENDING và CLAIMED. */
    List<OpenAccountRequest> listOpen(@Nullable AccountRequestStatus status, int batch) {
        return jdbc.sql("select * from plt.list_open_account_requests(cast(:status as text), :batch)")
                .param("status", status == null ? null : status.name())
                .param("batch", batch)
                .query((rs, row) -> new OpenAccountRequest(
                        rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        AccountRequestType.valueOf(rs.getString("request_type")),
                        rs.getString("username"),
                        rs.getString("email"),
                        rs.getString("display_name"),
                        rs.getObject("user_id", UUID.class),
                        AccountRequestStatus.valueOf(rs.getString("status")),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    /** Nhận yêu cầu PENDING; ném {@code ACCOUNT_REQUEST_INVALID_STATE} khi đã có người nhận hoặc đã xong. */
    void claim(UUID id, String actor) {
        int changed = call(
                "select plt.claim_account_request(:id, :actor, :now, :by)", id, spec -> spec.param("actor", actor));
        requireChanged(
                changed, "Yêu cầu không còn ở trạng thái chờ nhận (đã có bên khác nhận, đã xong hoặc đã bị từ chối)");
    }

    /** Báo xong yêu cầu đã nhận; {@code keycloakSub} bắt buộc với CREATE_USER và phải trống với DISABLE_USER. */
    void complete(UUID id, String actor, @Nullable UUID keycloakSub) {
        int changed = call(
                "select plt.complete_account_request(:id, :actor, cast(:sub as uuid), :now, :by)",
                id,
                spec -> spec.param("actor", actor).param("sub", keycloakSub));
        requireChanged(changed, "Yêu cầu không ở trạng thái đã nhận bởi bên này");
    }

    /** Từ chối yêu cầu chờ hoặc do chính bên này đã nhận. */
    void reject(UUID id, String actor, String reason) {
        int changed = call(
                "select plt.reject_account_request(:id, :actor, :reason, :now, :by)",
                id,
                spec -> spec.param("actor", actor).param("reason", reason));
        requireChanged(changed, "Yêu cầu không thể từ chối ở trạng thái hiện tại hoặc do bên khác đã nhận");
    }

    /** Tối đa {@code batch} (1..1000) yêu cầu CREATE_USER đã DONE mà hồ sơ chưa tạo. */
    List<ProvisionTarget> toProvision(int batch) {
        return jdbc.sql("select * from plt.list_account_requests_to_provision(:batch)")
                .param("batch", batch)
                .query((rs, row) ->
                        new ProvisionTarget(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class)))
                .list();
    }

    private static void requireChanged(int changed, String detail) {
        if (changed != 1) {
            throw new BusinessException(AccountRequestErrorCode.ACCOUNT_REQUEST_INVALID_STATE, detail);
        }
    }

    private int call(String sql, UUID id, Function<JdbcClient.StatementSpec, JdbcClient.StatementSpec> extra) {
        try {
            JdbcClient.StatementSpec spec = jdbc.sql(sql)
                    .param("id", id)
                    .param("now", Timestamp.from(clock.instant()))
                    .param("by", TenantContext.SYSTEM_USER_ID);
            Integer changed = extra.apply(spec).query(Integer.class).single();
            return changed == null ? 0 : changed;
        } catch (DataAccessException e) {
            String state = sqlState(e);
            if (NO_DATA_FOUND.equals(state)) {
                throw new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy yêu cầu tài khoản " + id);
            }
            if (UNIQUE_VIOLATION.equals(state)) {
                throw new BusinessException(
                        AccountRequestErrorCode.ACCOUNT_REQUEST_ACCOUNT_TAKEN,
                        "Tài khoản này đã là người dùng của một doanh nghiệp khác; tạo lại tài khoản với tên đăng nhập khác");
            }
            if (CHECK_VIOLATION.equals(state)) {
                throw new BusinessException(
                        CommonErrorCode.VALIDATION,
                        "keycloakSub bắt buộc với yêu cầu tạo tài khoản và phải để trống với yêu cầu khóa",
                        List.of(new FieldViolation("keycloakSub", "Bắt buộc khi tạo tài khoản, để trống khi khóa")));
            }
            throw e;
        }
    }

    private static @Nullable String sqlState(Throwable thrown) {
        for (Throwable current = thrown; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
