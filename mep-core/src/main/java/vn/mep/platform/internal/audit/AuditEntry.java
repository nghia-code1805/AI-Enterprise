package vn.mep.platform.internal.audit;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một dòng {@code plt.audit_log} đã dựng xong và đang chờ {@link AuditWriter} ghi (trước khi transaction commit). Mọi giá trị
 * được chốt <b>lúc Hibernate báo thay đổi</b> (người thực hiện, nguồn, {@code traceId}, giờ theo {@code Clock}, nội dung
 * thay đổi), không phải lúc ghi, nên dòng phản ánh đúng thời điểm và ngữ cảnh của thay đổi dù ghi muộn hơn ở lúc commit.
 *
 * @param actorKind   {@code USER}, {@code SERVICE} hoặc {@code SYSTEM}
 * @param entityType  {@code <schema>.<bảng>} của thực thể
 * @param action      {@code INSERT}, {@code UPDATE} hoặc {@code DELETE}
 * @param changesJson nội dung {@code changes} đã tuần tự hóa (xem {@code AuditTrail})
 */
record AuditEntry(
        UUID tenantId,
        Instant occurredAt,
        UUID actorId,
        String actorKind,
        @Nullable String source,
        @Nullable String clientIp,
        @Nullable String traceId,
        String entityType,
        UUID entityId,
        String action,
        String changesJson) {}
