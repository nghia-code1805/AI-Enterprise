package vn.mep.platform.internal.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Quét outbox định kỳ ({@code mep.outbox.poll-interval}, mặc định 3 giây, tính từ lúc lần quét trước xong) và gọi
 * {@link OutboxProcessor#processBatch()} (ADR 0017). <b>Không dùng ShedLock</b>: nhiều bản worker cùng quét được vì mỗi
 * sự kiện chỉ một bản khóa được dòng ({@code for update skip locked}); khóa theo lịch sẽ chỉ để một bản làm và bỏ phí
 * các bản còn lại. Lỗi của một lần quét (database mất kết nối…) được log, đếm vào {@code mep.outbox.scan.errors} rồi quét tiếp lần sau.
 */
@Component
@Profile("worker")
public class OutboxPoller {

    private static final Logger log = LoggerFactory.getLogger(OutboxPoller.class);

    private final OutboxProcessor processor;
    private final OutboxMetrics metrics;

    OutboxPoller(OutboxProcessor processor, OutboxMetrics metrics) {
        this.processor = processor;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${mep.outbox.poll-interval}")
    public void poll() {
        try {
            int attempted = processor.processBatch();
            if (attempted > 0) {
                log.debug("Outbox: đã xử lý {} sự kiện trong lần quét này", attempted);
            }
        } catch (RuntimeException e) {
            log.error("Lần quét outbox thất bại, sẽ quét lại sau", e);
            metrics.recordScanError();
        }
    }
}
