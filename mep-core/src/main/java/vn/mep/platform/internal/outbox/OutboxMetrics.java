package vn.mep.platform.internal.outbox;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Số liệu của outbox cho Prometheus (ADR 0017). Scrape không bao giờ chạy truy vấn database: mọi giá trị nằm trong bộ nhớ
 * và được làm mới ở <b>mỗi lần quét</b> của worker.
 * <ul>
 *   <li>{@code mep.outbox.events{status=pending|failed}}: tồn đọng của mọi tenant theo {@code plt.outbox_stats}.
 *       {@code pending} đếm <b>mọi</b> sự kiện {@code PENDING}, kể cả sự kiện đang chờ thử lại; {@code failed} là sự kiện
 *       hết số lần thử, chờ người xử lý (nên có cảnh báo khi {@code failed > 0});</li>
 *   <li>{@code mep.outbox.pending.oldest.age} (giây): tuổi của sự kiện {@code PENDING} cũ nhất (từ {@code created_at}), 0
 *       khi không có; cảnh báo "có việc kẹt" (kể cả việc đang chờ thử lại). Chỉ <b>mốc thời gian</b> của sự kiện cũ nhất
 *       được giữ từ lần đọc số liệu gần nhất, còn tuổi được tính từ {@code Clock} <b>lúc scrape</b>: nếu worker kẹt (một handler
 *       treo, lần quét không xong) thì gauge vẫn tăng dần thay vì đứng yên ở giá trị cũ;</li>
 *   <li>{@code mep.outbox.lag}: thời gian từ {@code created_at} tới lúc sự kiện {@code DONE}, ghi mỗi lần một sự kiện xong;</li>
 *   <li>{@code mep.outbox.handler.runs{handler, result=success|failure}}: số lần chạy của từng handler. Cả hai chuỗi của
 *       mọi handler đã đăng ký được tạo ngay lúc khởi động (giá trị 0), nên {@code rate()} và cảnh báo thấy chuỗi từ đầu
 *       thay vì chỉ sau lần chạy đầu tiên.</li>
 *   <li>{@code mep.outbox.scan.errors} ({@value #METRIC_SCAN_ERRORS}): số lần quét thất bại: không liệt kê được sự kiện đến hạn, không làm mới được
 *       số liệu tồn đọng, hoặc lỗi thoát khỏi {@code processBatch} (một lần quét hỏng chỉ đếm một lần); bộ
 *       đếm tạo ngay lúc khởi động (giá trị 0). Nhìn một mình thì hàng đợi vẫn trông bình thường khi poller liên tục lỗi
 *       (các gauge giữ giá trị của lần quét thành công cuối), nên cảnh báo cần cả bộ đếm này.</li>
 * </ul>
 * Mỗi bản worker báo số liệu toàn cục như nhau (hàng đợi dùng chung), nên khi tổng hợp nhiều bản dùng {@code max}, không
 * dùng {@code sum}.
 */
@Component
@Profile("worker")
class OutboxMetrics {

    /** Tên Micrometer của bộ đếm lần quét lỗi ({@code mep_outbox_scan_errors_total} ở Prometheus). */
    static final String METRIC_SCAN_ERRORS = "mep.outbox.scan.errors";

    private final MeterRegistry registry;
    private final Clock clock;
    private final Timer lag;
    private final Counter scanErrors;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    /** Mốc {@code created_at} của sự kiện PENDING cũ nhất ở lần đọc số liệu gần nhất; {@code null} khi không có. */
    private volatile @Nullable Instant oldestPendingAt;

    OutboxMetrics(MeterRegistry registry, Clock clock, OutboxHandlerRegistry handlers) {
        this.registry = registry;
        this.clock = clock;
        Gauge.builder("mep.outbox.events", pending, AtomicLong::get)
                .description("Sự kiện outbox chưa xong, kể cả đang chờ thử lại")
                .tag("status", "pending")
                .register(registry);
        Gauge.builder("mep.outbox.events", failed, AtomicLong::get)
                .description("Sự kiện outbox hết số lần thử, chờ người xử lý")
                .tag("status", "failed")
                .register(registry);
        Gauge.builder("mep.outbox.pending.oldest.age", this, OutboxMetrics::oldestPendingAgeSeconds)
                .description("Tuổi của sự kiện outbox PENDING cũ nhất, tính từ lúc được ghi")
                .baseUnit("seconds")
                .register(registry);
        this.lag = Timer.builder("mep.outbox.lag")
                .description("Từ lúc sự kiện outbox được ghi tới lúc DONE")
                .register(registry);
        this.scanErrors = Counter.builder(METRIC_SCAN_ERRORS)
                .description("Số lần quét outbox thất bại")
                .register(registry);
        for (String handler : handlers.handlerNames()) {
            runs(handler, true);
            runs(handler, false);
        }
    }

    /** Làm mới số liệu hàng đợi từ lần đọc {@code plt.outbox_stats} của lần quét này. */
    void updateBacklog(OutboxStats stats) {
        pending.set(stats.pending());
        failed.set(stats.failed());
        oldestPendingAt = stats.oldestPendingAt();
    }

    /** Tuổi (giây) của sự kiện PENDING cũ nhất tại <b>lúc gọi</b> (lúc scrape); 0 khi không có. */
    private long oldestPendingAgeSeconds() {
        Instant oldest = oldestPendingAt;
        return oldest == null
                ? 0
                : Math.max(0, Duration.between(oldest, clock.instant()).toSeconds());
    }

    /** Một lần quét outbox ném lỗi (đã được log); poller vẫn quét lại ở lần sau. */
    void recordScanError() {
        scanErrors.increment();
    }

    /** Một sự kiện vừa {@code DONE}: ghi độ trễ từ lúc được ghi. */
    void recordLag(Instant createdAt, Instant doneAt) {
        lag.record(Duration.between(createdAt, doneAt));
    }

    /** Một lần chạy handler xong (thành công hoặc ném lỗi, kể cả lỗi đọc payload). */
    void recordHandlerRun(String handler, boolean success) {
        runs(handler, success).increment();
    }

    private Counter runs(String handler, boolean success) {
        return registry.counter(
                "mep.outbox.handler.runs", "handler", handler, "result", success ? "success" : "failure");
    }
}
