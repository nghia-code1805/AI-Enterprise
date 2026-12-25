package vn.mep.integration.job;

import java.time.Duration;

/** Cách giãn các lần thử lại của một việc và cách ghi lỗi của nó. */
public final class JobRetry {

    private static final Duration FIRST_DELAY = Duration.ofSeconds(30);
    private static final Duration MAX_DELAY = Duration.ofHours(1);

    private JobRetry() {}

    /** Nghỉ sau lần thử thứ {@code attempts}: 30 giây, gấp đôi sau mỗi lần, tối đa một giờ. */
    public static Duration backoff(int attempts) {
        Duration delay = FIRST_DELAY.multipliedBy(1L << Math.min(Math.max(attempts, 1) - 1, 10));
        return delay.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : delay;
    }

    /** Lỗi viết gọn để ghi vào việc và nhật ký. */
    public static String describe(RuntimeException e) {
        return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
    }
}
