package vn.mep.platform.internal.outbox;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Số liệu hàng đợi của mọi tenant, từ {@code plt.outbox_stats}.
 *
 * @param pending         số sự kiện {@code PENDING} đã đến hạn xử lý (hàng chờ thật sự; sự kiện đang chờ thử lại ở
 *                        tương lai chưa tính)
 * @param failed          số sự kiện {@code FAILED} (hết số lần thử, chờ người xử lý)
 * @param oldestPendingAt {@code available_at} sớm nhất trong số {@code pending}; {@code null} khi không có sự kiện nào
 *                        chờ. Hiệu {@code now - oldestPendingAt} là độ trễ của worker
 */
public record OutboxStats(
        long pending, long failed, @Nullable Instant oldestPendingAt) {}
