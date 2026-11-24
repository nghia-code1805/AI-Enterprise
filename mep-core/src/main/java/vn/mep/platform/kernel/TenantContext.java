package vn.mep.platform.kernel;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Tenant và người dùng của phiên đang chạy trên luồng hiện tại (mục 9.4; ADR 0004). Transaction đọc ngữ cảnh này
 * lúc bắt đầu để đặt biến phiên {@code app.tenant_id} cho Row-Level Security của PostgreSQL.
 * <p>
 * Cách dùng:
 * <ul>
 *   <li>M3 (bảo mật) sẽ điền ngữ cảnh từ claim trong JWT bằng một filter ở đầu mỗi request; tenant không bao giờ
 *       lấy từ path, query, header hay body (quy tắc {@code TENANT_NOT_FROM_REQUEST});</li>
 *   <li>job của worker (không có người dùng đăng nhập) dùng {@link #runAs} với {@link #SYSTEM_USER_ID};</li>
 *   <li>ngữ cảnh gắn với luồng ({@link ThreadLocal}) và <b>không tự truyền sang luồng khác</b>: code chuyển việc
 *       sang executor phải tự mở lại phạm vi bằng {@link #callAs}/{@link #runAs} trong luồng đó.</li>
 * </ul>
 * Phạm vi lồng nhau được hỗ trợ: thoát phạm vi trong (kể cả khi ném ngoại lệ) thì phạm vi ngoài được khôi phục.
 * <p>
 * Lưu ý: tenant chỉ được đọc <b>một lần, khi transaction bắt đầu</b>. Đổi tenant giữa chừng một transaction không
 * có tác dụng với transaction đó; muốn làm việc dưới tenant khác thì mở transaction mới (REQUIRES_NEW) trong phạm vi
 * mới.
 */
public final class TenantContext {

    /** Người dùng giả đại diện cho hệ thống (job, outbox, migration dữ liệu): UUID toàn số 0. */
    public static final UUID SYSTEM_USER_ID = new UUID(0L, 0L);

    private static final ThreadLocal<@Nullable Scope> CURRENT = new ThreadLocal<>();

    private TenantContext() {}

    /** Tenant của phiên hiện tại; rỗng khi đang ngoài mọi phạm vi. */
    public static Optional<UUID> currentTenantId() {
        Scope scope = CURRENT.get();
        return scope == null ? Optional.empty() : Optional.of(scope.tenantId());
    }

    /** Người dùng của phiên hiện tại; rỗng khi đang ngoài mọi phạm vi. */
    public static Optional<UUID> currentUserId() {
        Scope scope = CURRENT.get();
        return scope == null ? Optional.empty() : Optional.of(scope.userId());
    }

    /**
     * Tenant của phiên hiện tại, dùng ở chỗ nghiệp vụ không thể chạy thiếu tenant.
     *
     * @throws IllegalStateException khi đang ngoài mọi phạm vi
     */
    public static UUID requireTenantId() {
        return currentTenantId()
                .orElseThrow(() -> new IllegalStateException(
                        "Không xác định được tenant của phiên hiện tại: cần chạy trong TenantContext.callAs/runAs"
                                + " (request thật thì tenant do filter đọc từ JWT)."));
    }

    /**
     * Chạy {@code action} dưới tenant và người dùng đã cho rồi trả kết quả của nó. Phạm vi ngoài (nếu có) được
     * khôi phục khi {@code action} xong hoặc ném ngoại lệ.
     */
    public static <T extends @Nullable Object> T callAs(UUID tenantId, UUID userId, Supplier<T> action) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(action, "action");
        Scope outer = CURRENT.get();
        CURRENT.set(new Scope(tenantId, userId));
        try {
            return action.get();
        } finally {
            if (outer == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(outer);
            }
        }
    }

    /**
     * Chạy {@code action} <b>không có tenant</b>: phạm vi ngoài (nếu có) bị gỡ trong lúc chạy và được khôi phục khi
     * {@code action} xong hoặc ném ngoại lệ. Dành cho việc chung của hệ thống không thuộc tenant nào (job dọn dữ liệu
     * qua hàm {@code SECURITY DEFINER}); bảng có RLS trong phạm vi này thấy 0 dòng. Cùng quy tắc với {@link #callAs}:
     * chỉ được gọi ở nơi được phép đổi phạm vi tenant ({@code TENANT_SCOPE_ONLY_IN_ENTRY_POINTS}).
     */
    public static <T extends @Nullable Object> T callWithoutTenant(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        Scope outer = CURRENT.get();
        CURRENT.remove();
        try {
            return action.get();
        } finally {
            if (outer != null) {
                CURRENT.set(outer);
            }
        }
    }

    /** Như {@link #callAs} cho đoạn code không trả giá trị. */
    public static void runAs(UUID tenantId, UUID userId, Runnable action) {
        Objects.requireNonNull(action, "action");
        callAs(tenantId, userId, () -> {
            action.run();
            return null;
        });
    }

    /** Cặp tenant và người dùng của một phạm vi. */
    private record Scope(UUID tenantId, UUID userId) {}
}
