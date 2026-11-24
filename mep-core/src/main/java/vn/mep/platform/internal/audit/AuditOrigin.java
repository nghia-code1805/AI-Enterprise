package vn.mep.platform.internal.audit;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * "Từ đâu" của một thay đổi, ghi vào {@code plt.audit_log} (ADR 0017): {@code source} là {@code HTTP <METHOD> <path>}
 * (do {@code AuditOriginFilter} đặt cho mỗi request), {@code job:<tên>} hoặc {@code outbox:<handler>} (do
 * {@code WorkerScope} đặt cho mỗi đoạn việc của worker); {@code clientIp} là {@code request.getRemoteAddr()} (job không
 * có).
 * <p>
 * Gắn với luồng ({@link ThreadLocal}) và <b>không tự truyền sang luồng khác</b>, giống {@code TenantContext}. Phạm vi lồng
 * nhau được hỗ trợ: thoát phạm vi trong (kể cả khi ném ngoại lệ) thì phạm vi ngoài được khôi phục. Ngoài mọi phạm vi (test,
 * code chạy không qua request hay worker) thì {@link #current()} rỗng và dòng nhật ký có {@code source} và {@code client_ip}
 * rỗng.
 *
 * @param source   nơi phát sinh; cắt còn {@value #MAX_SOURCE_LENGTH} ký tự (độ rộng cột {@code source})
 * @param clientIp địa chỉ IP (IPv4 hoặc IPv6) của máy gọi, dạng chuỗi hợp lệ cho kiểu {@code inet}; {@code null} khi không có
 */
public record AuditOrigin(String source, @Nullable String clientIp) {

    /** Độ rộng cột {@code plt.audit_log.source}. */
    public static final int MAX_SOURCE_LENGTH = 200;

    private static final ThreadLocal<@Nullable AuditOrigin> CURRENT = new ThreadLocal<>();

    public AuditOrigin {
        Objects.requireNonNull(source, "source");
        source = truncate(source);
    }

    /** Nguồn của phạm vi đang chạy trên luồng hiện tại; rỗng khi đang ngoài mọi phạm vi. */
    public static Optional<AuditOrigin> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    /**
     * Chạy {@code action} với {@code origin} là nguồn của mọi thay đổi trong lúc đó, rồi khôi phục phạm vi ngoài (nếu có) khi
     * {@code action} xong hoặc ném ngoại lệ.
     */
    public static <T extends @Nullable Object> T callWith(AuditOrigin origin, Supplier<T> action) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(action, "action");
        AuditOrigin outer = CURRENT.get();
        CURRENT.set(origin);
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

    /** Cắt không làm đôi một cặp thay thế (ký tự ngoài mặt phẳng cơ bản), để chuỗi luôn hợp lệ khi ghi xuống database. */
    private static String truncate(String value) {
        if (value.length() <= MAX_SOURCE_LENGTH) {
            return value;
        }
        int end = MAX_SOURCE_LENGTH;
        if (Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end);
    }
}
