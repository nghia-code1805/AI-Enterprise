package vn.mep.platform.internal.outbox;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một sự kiện đã khóa dòng ({@code for update skip locked}) trong transaction của handler, kèm nội dung để dựng
 * {@code OutboxMessage} và payload. Chỉ sống trong transaction đó: khóa nhả khi transaction kết thúc.
 *
 * @param eventId       id của {@code plt.outbox_event}
 * @param tenantId      tenant sở hữu sự kiện
 * @param eventType     loại sự kiện
 * @param aggregateType loại đối tượng phát sinh sự kiện
 * @param aggregateId   id của đối tượng phát sinh sự kiện
 * @param createdAt     thời điểm sự kiện được ghi
 * @param traceId       traceId của request đã phát sinh sự kiện, hoặc {@code null}
 * @param payload       nội dung sự kiện dạng chuỗi JSON (chưa giải mã)
 */
public record LockedEvent(
        UUID eventId,
        UUID tenantId,
        String eventType,
        String aggregateType,
        UUID aggregateId,
        Instant createdAt,
        @Nullable String traceId,
        String payload) {}
