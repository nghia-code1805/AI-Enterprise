package vn.mep.platform.internal.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình của outbox (khóa {@code mep.outbox.*} trong {@code application.yml}, ADR 0017). Mọi giá trị bắt buộc dương;
 * thiếu hoặc không dương thì lõi không khởi động và thông báo nêu đúng tên khóa.
 *
 * @param pollInterval    nghỉ giữa hai lần quét của poller (tính từ lúc lần quét trước xong)
 * @param batchSize       số sự kiện tối đa mỗi lần quét (hàm liệt kê kẹp ở 1000)
 * @param maxAttempts     số lần thất bại tối đa; thất bại lần này thì sự kiện chuyển {@code FAILED}
 * @param backoffInitial  giãn cách sau lần thất bại đầu tiên
 * @param backoffMax      trần của giãn cách thử lại
 * @param retention       giữ sự kiện {@code DONE} bao lâu (tính từ {@code processed_at}) trước khi job dọn xóa
 * @param purgeBatchSize  số sự kiện xóa mỗi lô của job dọn (hàm dọn kẹp ở 10000)
 */
@ConfigurationProperties("mep.outbox")
record OutboxProperties(
        Duration pollInterval,
        int batchSize,
        int maxAttempts,
        Duration backoffInitial,
        Duration backoffMax,
        Duration retention,
        int purgeBatchSize) {

    OutboxProperties {
        requirePositive(pollInterval, "mep.outbox.poll-interval");
        requirePositive(batchSize, "mep.outbox.batch-size");
        requirePositive(maxAttempts, "mep.outbox.max-attempts");
        requirePositive(backoffInitial, "mep.outbox.backoff-initial");
        requirePositive(backoffMax, "mep.outbox.backoff-max");
        requirePositive(retention, "mep.outbox.retention");
        requirePositive(purgeBatchSize, "mep.outbox.purge-batch-size");
    }

    private static void requirePositive(Duration value, String name) {
        // Kiểm null tường minh: giá trị đến từ cấu hình ngoài, thiếu khóa thì phải báo đúng tên khóa.
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " phải được khai báo và lớn hơn 0 (nhận được: " + value + ")");
        }
    }

    private static void requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " phải được khai báo và lớn hơn 0 (nhận được: " + value + ")");
        }
    }
}
