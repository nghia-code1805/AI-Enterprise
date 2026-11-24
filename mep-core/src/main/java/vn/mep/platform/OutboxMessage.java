package vn.mep.platform;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Phần "phong bì" của một sự kiện outbox mà {@link OutboxHandler} nhận cùng với nội dung đã giải mã (ADR 0017).
 *
 * @param eventId       id của sự kiện ({@code plt.outbox_event.id}); ổn định qua các lần thử lại, dùng làm khóa chống xử lý
 *                      trùng ở hệ thống ngoài
 * @param tenantId      tenant sở hữu sự kiện; handler chạy dưới đúng tenant này
 * @param eventType     loại sự kiện, dạng {@code <module>.<Tên>}
 * @param aggregateType loại đối tượng phát sinh sự kiện, dạng {@code <module>.<bảng>}
 * @param aggregateId   id của đối tượng phát sinh sự kiện
 * @param occurredAt    thời điểm sự kiện được ghi (cũng là thời điểm đầu tiên nó đủ điều kiện xử lý)
 * @param traceId       traceId của request đã phát sinh sự kiện; {@code null} nếu ghi ngoài request
 */
public record OutboxMessage(
        UUID eventId,
        UUID tenantId,
        String eventType,
        String aggregateType,
        UUID aggregateId,
        Instant occurredAt,
        @Nullable String traceId) {}
