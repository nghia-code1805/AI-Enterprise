package vn.mep.platform.internal.outbox;

import java.time.Instant;
import java.util.UUID;

/**
 * Một sự kiện outbox {@code FAILED} trong danh sách của bên vận hành (ADR 0033): chỉ id, tenant, loại, số lần thử và thời điểm,
 * không có nội dung hay lỗi gốc (có thể mang dữ liệu của tenant).
 *
 * @param eventId   id sự kiện
 * @param tenantId  tenant sở hữu
 * @param eventType loại sự kiện
 * @param attempts  số lần đã thử
 * @param createdAt lúc ghi sự kiện
 * @param failedAt  lúc chuyển {@code FAILED} (lần sửa cuối)
 */
public record FailedEvent(
        UUID eventId, UUID tenantId, String eventType, int attempts, Instant createdAt, Instant failedAt) {}
