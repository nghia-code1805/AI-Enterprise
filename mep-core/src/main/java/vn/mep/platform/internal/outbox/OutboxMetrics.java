package vn.mep.platform.internal.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Số liệu của outbox cho Prometheus (ADR 0017):
 * <ul>
 *   <li>{@code mep.outbox.events{status=pending|failed}}: tồn đọng của mọi tenant theo {@code plt.outbox_stats}.
 *       {@code pending} đếm <b>mọi</b> sự kiện {@code PENDING}, kể cả sự kiện đang chờ thử lại; {@code failed} là sự kiện
 *       hết số lần thử, chờ người xử lý (nên có cảnh báo khi {@code failed > 0}). Giá trị nằm trong {@link AtomicLong} và
 *       được làm mới ở <b>mỗi lần quét</b> của worker: scrape không bao giờ chạy truy vấn;</li>
 *   <li>{@code mep.outbox.pending.oldest.age} (giây): tuổi của sự kiện {@code PENDING} cũ nhất (từ {@code created_at}), 0
 *       khi không có; cảnh báo "có việc kẹt" (kể cả việc đang chờ thử lại);</li>
 *   <li>{@code mep.outbox.lag}: thời gian từ {@code created_at} tới lúc sự kiện {@code DONE}, ghi mỗi lần một sự kiện xong;</li>
 *   <li>{@code mep.outbox.handler.runs{handler, result=success|failure}}: số lần chạy của từng handler.</li>
 * </ul>
 * Mỗi bản worker báo số liệu toàn cục như nhau (hàng đợi dùng chung), nên khi tổng hợp nhiều bản dùng {@code max}, không
 * dùng {@code sum}.
 */
@Component
@Profile("worker")
class OutboxMetrics {

    private final MeterRegistry registry;
    private final Timer lag;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong oldestPendingAgeSeconds = new AtomicLong();

    OutboxMetrics(MeterRegistry registry) {
        this.registry = registry;
        Gauge.builder("mep.outbox.events", pending, AtomicLong::get)
                .description("Sự kiện outbox chưa xong, kể cả đang chờ thử lại")
                .tag("status", "pending")
                .register(registry);
        Gauge.builder("mep.outbox.events", failed, AtomicLong::get)
                .description("Sự kiện outbox hết số lần thử, chờ người xử lý")
                .tag("status", "failed")
                .register(registry);
        Gauge.builder("mep.outbox.pending.oldest.age", oldestPendingAgeSeconds, AtomicLong::get)
                .description("Tuổi của sự kiện outbox PENDING cũ nhất, tính từ lúc được ghi")
                .baseUnit("seconds")
                .register(registry);
        this.lag = Timer.builder("mep.outbox.lag")
                .description("Từ lúc sự kiện outbox được ghi tới lúc DONE")
                .register(registry);
    }

    /** Làm mới ba gauge từ số liệu hàng đợi của lần quét này. */
    void updateBacklog(OutboxStats stats, Instant now) {
        pending.set(stats.pending());
        failed.set(stats.failed());
        Instant oldest = stats.oldestPendingAt();
        oldestPendingAgeSeconds.set(
                oldest == null ? 0 : Math.max(0, Duration.between(oldest, now).toSeconds()));
    }

    /** Một sự kiện vừa {@code DONE}: ghi độ trễ từ lúc được ghi. */
    void recordLag(Instant createdAt, Instant doneAt) {
        lag.record(Duration.between(createdAt, doneAt));
    }

    /** Một lần chạy handler xong (thành công hoặc ném lỗi, kể cả lỗi đọc payload). */
    void recordHandlerRun(String handler, boolean success) {
        registry.counter("mep.outbox.handler.runs", "handler", handler, "result", success ? "success" : "failure")
                .increment();
    }
}
