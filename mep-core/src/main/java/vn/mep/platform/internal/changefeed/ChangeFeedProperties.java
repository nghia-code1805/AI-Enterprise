package vn.mep.platform.internal.changefeed;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình của change feed (khóa {@code mep.change-feed.*} trong {@code application.yml}, ADR 0017). Mọi giá trị bắt buộc
 * dương; thiếu hoặc không dương thì lõi không khởi động và thông báo nêu đúng tên khóa.
 *
 * @param retention  giữ dòng change feed bao lâu (tính từ {@code changed_at}) trước khi job dọn xóa
 * @param maxChanges số thay đổi tối đa mỗi lần {@code GET /api/updates} trả về; nhiều hơn thì {@code hasMore}
 */
@ConfigurationProperties("mep.change-feed")
record ChangeFeedProperties(Duration retention, int maxChanges) {

    ChangeFeedProperties {
        // Kiểm null tường minh: giá trị đến từ cấu hình ngoài, thiếu khóa thì phải báo đúng tên khóa.
        if (retention == null || retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException(
                    "mep.change-feed.retention phải được khai báo và lớn hơn 0 (nhận được: " + retention + ")");
        }
        if (maxChanges <= 0) {
            throw new IllegalArgumentException(
                    "mep.change-feed.max-changes phải được khai báo và lớn hơn 0 (nhận được: " + maxChanges + ")");
        }
    }
}
