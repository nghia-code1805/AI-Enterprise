package vn.mep.platform.internal.outbox;

import java.util.UUID;

/**
 * Một sự kiện đến hạn xử lý, do {@code plt.claim_outbox_events} liệt kê: chỉ đủ để worker mở transaction đúng tenant rồi đọc
 * nội dung sự kiện dưới Row-Level Security. Chưa phải "đã giành được": hai worker có thể cùng nhận một ứng viên, và người
 * thắng là người khóa được dòng (ADR 0017).
 *
 * @param eventId   id của {@code plt.outbox_event}
 * @param tenantId  tenant sở hữu sự kiện
 * @param eventType loại sự kiện, để chọn handler
 */
public record OutboxCandidate(UUID eventId, UUID tenantId, String eventType) {}
