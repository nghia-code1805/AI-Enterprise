package vn.mep.platform.internal.outbox;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Tồn đọng của hàng đợi outbox ở mọi tenant, từ {@code plt.outbox_stats}, cho người vận hành và metric của worker.
 *
 * @param pending         số sự kiện {@code PENDING}, <b>kể cả</b> sự kiện đang chờ thử lại ({@code available_at} ở tương
 *                        lai): tất cả những gì chưa xử lý xong
 * @param failed          số sự kiện {@code FAILED} (hết số lần thử, chờ người xử lý)
 * @param oldestPendingAt {@code created_at} sớm nhất trong số {@code pending}, tức tuổi của sự kiện chưa xử lý lâu nhất
 *                        (cảnh báo độ trễ); {@code null} khi không có sự kiện nào chờ
 */
public record OutboxStats(
        long pending, long failed, @Nullable Instant oldestPendingAt) {}
