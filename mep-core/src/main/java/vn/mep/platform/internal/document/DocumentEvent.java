package vn.mep.platform.internal.document;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một dòng của {@code plt.document_event}: ai làm gì với chứng từ, lúc nào.
 *
 * @param action     hành động
 * @param levelNo    cấp duyệt của lần {@link DocumentAction#APPROVE}, {@code null} với hành động khác
 * @param actorId    người thực hiện
 * @param occurredAt thời điểm
 * @param comment    ý kiến, {@code null} khi không có
 */
public record DocumentEvent(
        DocumentAction action,
        @Nullable Integer levelNo,
        UUID actorId,
        Instant occurredAt,
        @Nullable String comment) {}
