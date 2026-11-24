package vn.mep.platform.internal.outbox;

import java.time.Duration;

/**
 * Giãn cách giữa các lần thử lại một sự kiện outbox (ADR 0017): lần thử thứ {@code n} chờ
 * {@code min(initial × 2^(n−1), max)} kể từ lần thất bại thứ {@code n}. Mặc định {@code 10s}, {@code 20s}, {@code 40s}…
 * tới trần {@code 1h} ({@code mep.outbox.backoff-initial}, {@code mep.outbox.backoff-max}). Lớp bất biến, an toàn khi
 * dùng từ nhiều luồng.
 */
final class OutboxBackoff {

    private final Duration initial;
    private final Duration max;

    OutboxBackoff(Duration initial, Duration max) {
        if (initial.isZero() || initial.isNegative()) {
            throw new IllegalArgumentException("Giãn cách đầu tiên phải lớn hơn 0 (nhận được: " + initial + ")");
        }
        if (max.isZero() || max.isNegative()) {
            throw new IllegalArgumentException("Giãn cách tối đa phải lớn hơn 0 (nhận được: " + max + ")");
        }
        this.initial = initial;
        this.max = max;
    }

    /**
     * Thời gian chờ trước lần thử kế tiếp, sau lần thất bại thứ {@code attempt}.
     *
     * @param attempt số lần đã thất bại, từ 1
     * @throws IllegalArgumentException khi {@code attempt} nhỏ hơn 1
     */
    Duration delayForAttempt(int attempt) {
        if (attempt < 1) {
            throw new IllegalArgumentException("Lần thử phải từ 1 trở lên (nhận được: " + attempt + ")");
        }
        Duration half = max.dividedBy(2);
        Duration delay = initial;
        // Nhân đôi tới khi chạm trần; dừng ngay khi đạt trần nên số vòng chỉ tối đa chừng 63 dù attempt lớn đến đâu, và
        // phép nhân chỉ chạy khi delay <= max / 2 nên không bao giờ tràn.
        for (int i = 1; i < attempt && delay.compareTo(max) < 0; i++) {
            delay = delay.compareTo(half) > 0 ? max : delay.multipliedBy(2);
        }
        return delay.compareTo(max) > 0 ? max : delay;
    }
}
