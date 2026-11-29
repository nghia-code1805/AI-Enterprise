package vn.mep.platform.internal.web;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

/**
 * Danh tính đi kèm mọi dòng log (M6, ADR 0019): ba khóa MDC {@value #TENANT_ID}, {@value #USER_ID} và {@value #ACTOR}, cùng
 * {@value TraceIds#MDC_KEY} của {@link TraceIds}. Log JSON của lõi đưa nguyên MDC thành các trường, nên bộ phận vận hành lọc được
 * log theo tenant hay người dùng; metric thì không bao giờ mang hai giá trị này (số chuỗi theo tenant quá lớn).
 * <p>
 * Giá trị chỉ là <b>UUID dạng chuỗi</b> ({@code tenantId}, {@code userId}) hoặc tên đoạn việc của worker ({@code actor}, như
 * {@code job:outbox-purge}, {@code outbox:accounting-posting}); không bao giờ là tên, email, tên đăng nhập hay nội dung token:
 * log đi qua nhiều hệ thống và giữ lâu hơn dữ liệu nghiệp vụ.
 * <ul>
 *   <li>Request của người dùng: {@code TenantContextFilter} đặt {@code tenantId} và {@code userId} (lấy từ token đã kiểm chứng);
 *       {@code actor} không có.</li>
 *   <li>Đoạn việc của worker: {@code WorkerScope} đặt {@code actor} và (nếu có tenant) {@code tenantId}. Worker không có người
 *       dùng thật nên <b>không</b> đặt {@code userId} (không dùng {@code SYSTEM_USER_ID} giả làm người dùng): người ta lọc
 *       "việc của hệ thống" bằng {@code actor}, "việc của người dùng" bằng {@code userId}, và hai tập đó không lẫn nhau.</li>
 * </ul>
 * <b>Mỗi phạm vi đặt cả ba khóa</b>: khóa không có giá trị bị gỡ khỏi MDC trong phạm vi (như {@code tenantId} lúc
 * {@code WorkerScope.callGlobal}, hay {@code userId} bị bỏ sót từ một phạm vi ngoài), và khi phạm vi đóng, cả ba được trả về
 * <b>đúng giá trị trước đó</b> (hoặc gỡ nếu trước đó không có), kể cả khi lỗi và khi các phạm vi lồng nhau. Luồng của
 * container và của scheduler được dùng lại, nên không để rò sang request hay việc sau.
 */
public final class LogContext {

    /** Khóa MDC của tenant ({@code UUID}). */
    public static final String TENANT_ID = "tenantId";

    /** Khóa MDC của người dùng thật ({@code UUID}); worker không đặt. */
    public static final String USER_ID = "userId";

    /** Khóa MDC của đoạn việc hệ thống ({@code job:<tên>}, {@code outbox:<tên>}); request của người dùng không đặt. */
    public static final String ACTOR = "actor";

    private LogContext() {}

    /**
     * Mở phạm vi log: đặt (hoặc gỡ, khi {@code null}) ba khóa và trả về đối tượng để đóng bằng {@code try-with-resources}.
     * Đóng không ném ngoại lệ.
     */
    public static Scope open(@Nullable UUID tenantId, @Nullable UUID userId, @Nullable String actor) {
        Scope scope = new Scope(MDC.get(TENANT_ID), MDC.get(USER_ID), MDC.get(ACTOR));
        set(TENANT_ID, tenantId == null ? null : tenantId.toString());
        set(USER_ID, userId == null ? null : userId.toString());
        set(ACTOR, actor);
        return scope;
    }

    private static void set(String key, @Nullable String value) {
        if (value == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, value);
        }
    }

    /** Giá trị cũ của ba khóa, trả về khi đóng. */
    public static final class Scope implements AutoCloseable {

        private final @Nullable String tenantId;
        private final @Nullable String userId;
        private final @Nullable String actor;

        private Scope(@Nullable String tenantId, @Nullable String userId, @Nullable String actor) {
            this.tenantId = tenantId;
            this.userId = userId;
            this.actor = actor;
        }

        @Override
        public void close() {
            set(TENANT_ID, tenantId);
            set(USER_ID, userId);
            set(ACTOR, actor);
        }
    }
}
