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
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.SystemActor;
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
 * Cả ba được trả về <b>đúng như trước</b> khi đoạn việc xong, kể cả khi nó ném lỗi và khi các phạm vi lồng nhau:
 * {@code SecurityContext} cũ được đặt lại nguyên đối tượng, {@code traceId} cũ (hoặc không có) được khôi phục. Luồng của
 * scheduler được dùng lại cho việc khác nên không để rò danh tính hay tenant sang việc sau.
 * <p>
 * Là lớp {@code @Profile("worker")} nên được mở {@code TenantContext.callAs} (quy tắc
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
     */
    public <T extends @Nullable Object> T callInTenant(
            UUID tenantId, String actorName, Set<String> permissions, Supplier<T> action) {
        Objects.requireNonNull(tenantId, "tenantId");
        return withIdentity(
                actorName, permissions, () -> TenantContext.callAs(tenantId, TenantContext.SYSTEM_USER_ID, action));
    }

    /**
     * Chạy {@code action} không gắn tenant: việc chung của hệ thống (dọn dữ liệu, liệt kê việc qua hàm
     * {@code SECURITY DEFINER}). Truy cập bảng có RLS trong phạm vi này thấy 0 dòng; muốn đụng dữ liệu của tenant thì
     * mở thêm {@link #callInTenant} cho từng tenant.
     */
    public <T extends @Nullable Object> T callGlobal(String actorName, Set<String> permissions, Supplier<T> action) {
        return withIdentity(actorName, permissions, action);
    }

    private static <T extends @Nullable Object> T withIdentity(
            String actorName, Set<String> permissions, Supplier<T> action) {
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
        try {
            return action.get();
        } finally {
            if (previousTraceId == null) {
                MDC.remove(TraceIds.MDC_KEY);
            }
            SecurityContextHolder.setContext(previousContext);
        }
    }
}
