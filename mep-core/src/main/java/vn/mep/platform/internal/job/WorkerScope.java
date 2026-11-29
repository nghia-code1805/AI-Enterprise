package vn.mep.platform.internal.job;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mep.platform.internal.audit.AuditOrigin;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.SystemActor;
import vn.mep.platform.internal.web.LogContext;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.platform.kernel.TenantContext;

/**
 * Nơi duy nhất của worker dựng ngữ cảnh cho một đoạn việc tự chạy (job theo lịch, handler outbox; ADR 0017): ai làm
 * ({@link SystemActor} trong {@code SecurityContext}), làm cho tenant nào ({@link TenantContext}) và dòng log nào thuộc
 * đoạn việc này (MDC {@code traceId}). Worker không có request nên không có filter đặt giúp ba thứ đó.
 * <p>
 * Nhờ có {@code SecurityContext}, {@code @PreAuthorize("hasAuthority(...)")} ở service dùng chung vẫn chạy khi gọi từ
 * worker và đòi đúng quyền mà job hay handler <b>khai báo</b> (tham số {@code permissions}): không có quyền thì
 * {@code AccessDeniedException}, không có đường tắt cho worker. Người dùng của transaction là
 * {@link TenantContext#SYSTEM_USER_ID}; {@code CurrentUser.current()} vẫn rỗng (principal không phải người dùng).
 * <p>
 * Cùng lúc đặt MDC của log ({@link LogContext}): {@code actor} = {@code actorName}, {@code tenantId} khi có tenant (gỡ ở
 * {@link #callGlobal}), và <b>không</b> có {@code userId}: worker không có người dùng thật nên không giả {@code SYSTEM_USER_ID}
 * thành người dùng trong log; lọc việc của hệ thống bằng {@code actor}. Log của {@code JobRunner} ghi tên job ở nội dung dòng,
 * còn {@code actor} là trường cấu trúc của mọi dòng log trong đoạn việc (không chỉ dòng của {@code JobRunner}).
 * <p>
 * Cùng lúc đặt {@code AuditOrigin} (nguồn của nhật ký thay đổi) là tên đoạn việc, và trả về như trước khi xong.
 * <p>
 * Cả ba được trả về <b>đúng như trước</b> khi đoạn việc xong, kể cả khi nó ném lỗi và khi các phạm vi lồng nhau:
 * {@code SecurityContext} cũ được đặt lại nguyên đối tượng, {@code traceId} cũ (hoặc không có) được khôi phục. Luồng của
 * scheduler được dùng lại cho việc khác nên không để rò danh tính hay tenant sang việc sau.
 * <p>
 * Chỉ mở phạm vi <b>ngoài</b> transaction: transaction đặt {@code app.tenant_id} một lần lúc bắt đầu, nên mở phạm vi
 * mới giữa chừng không đổi tenant của nó mà vẫn chạy phần việc như thể đã đổi. Cả hai phương thức ném
 * {@code IllegalStateException} khi đang trong transaction; transaction mở bên trong phạm vi thì bình thường.
 * <p>
 * Là lớp {@code @Profile("worker")} nên được mở {@code TenantContext.callAs}/{@code callWithoutTenant} (quy tắc
 * {@code TENANT_SCOPE_ONLY_IN_ENTRY_POINTS}); tiến trình api không có bean này.
 */
@Component
@Profile("worker")
public class WorkerScope {

    /**
     * Chạy {@code action} cho một tenant: {@link TenantContext} là {@code (tenantId, SYSTEM_USER_ID)}, nên transaction
     * mở trong đó đặt {@code app.tenant_id} và chịu RLS như request của tenant đó.
     *
     * @param actorName   {@code job:<tên job>} hoặc {@code outbox:<tên handler>}
     * @param permissions quyền job hay handler khai báo, để {@code @PreAuthorize} ở service kiểm
     * @throws IllegalStateException khi đang trong một transaction: tenant của transaction đã đặt từ lúc nó bắt đầu, nên
     *                               đổi phạm vi giữa chừng sẽ ngầm vẫn dùng tenant cũ (xem {@link TenantContext})
     */
    public <T extends @Nullable Object> T callInTenant(
            UUID tenantId, String actorName, Set<String> permissions, Supplier<T> action) {
        Objects.requireNonNull(tenantId, "tenantId");
        requireNoTransaction("callInTenant");
        return withIdentity(
                tenantId,
                actorName,
                permissions,
                () -> TenantContext.callAs(tenantId, TenantContext.SYSTEM_USER_ID, action));
    }

    /**
     * Chạy {@code action} không gắn tenant: việc chung của hệ thống (dọn dữ liệu, liệt kê việc qua hàm
     * {@code SECURITY DEFINER}). Tenant của phạm vi ngoài (nếu có) bị gỡ trong lúc chạy và được khôi phục sau đó, nên
     * truy cập bảng có RLS trong phạm vi này thấy 0 dòng; muốn đụng dữ liệu của tenant thì mở thêm
     * {@link #callInTenant} cho từng tenant.
     *
     * @throws IllegalStateException khi đang trong một transaction (cùng lý do với {@link #callInTenant})
     */
    public <T extends @Nullable Object> T callGlobal(String actorName, Set<String> permissions, Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        requireNoTransaction("callGlobal");
        return withIdentity(null, actorName, permissions, () -> TenantContext.callWithoutTenant(action));
    }

    /**
     * Mở phạm vi trong một transaction đang chạy là lỗi lập trình: transaction đã đặt {@code app.tenant_id} lúc bắt đầu,
     * nên tenant mới không có tác dụng với nó và phần việc bên trong âm thầm chạy dưới tenant cũ (hoặc không tenant).
     * Mở phạm vi trước, rồi mới mở transaction bên trong.
     */
    private static void requireNoTransaction(String method) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("WorkerScope." + method + " không được gọi trong một transaction đang chạy:"
                    + " tenant của transaction đã được đặt từ lúc bắt đầu nên đổi phạm vi ở đây sẽ không có tác dụng."
                    + " Mở phạm vi trước, rồi mở transaction bên trong nó.");
        }
    }

    private static <T extends @Nullable Object> T withIdentity(
            @Nullable UUID tenantId, String actorName, Set<String> permissions, Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        MepAuthenticationToken authentication = new MepAuthenticationToken(new SystemActor(actorName, permissions));

        SecurityContext previousContext = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);

        String previousTraceId = MDC.get(TraceIds.MDC_KEY);
        if (previousTraceId == null) {
            MDC.put(TraceIds.MDC_KEY, TraceIds.newTraceId());
        }
        // MDC của log (LogContext): tenantId (nếu có) và actor là tên đoạn việc; không có userId vì worker không có
        // người dùng thật.
        try (LogContext.Scope ignored = LogContext.open(tenantId, null, actorName)) {
            // "Từ đâu" của nhật ký thay đổi: tên job hay handler (job:<tên>, outbox:<handler>), không có địa chỉ máy
            // gọi.
            return AuditOrigin.callWith(new AuditOrigin(actorName, null), action);
        } finally {
            if (previousTraceId == null) {
                MDC.remove(TraceIds.MDC_KEY);
            }
            SecurityContextHolder.setContext(previousContext);
        }
    }
}
