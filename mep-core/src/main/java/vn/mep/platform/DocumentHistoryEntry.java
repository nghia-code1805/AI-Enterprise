package vn.mep.platform;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một dòng lịch sử của chứng từ ({@code plt.document_event}, ADR 0022 và 0026), do {@link DocumentLifecycle#history} trả về:
 * ai làm gì với chứng từ, lúc nào, ở cấp duyệt nào, kèm ý kiến.
 *
 * @param action              hành động
 * @param levelNo             cấp duyệt (từ 1) của lần {@link Action#APPROVE}, {@code null} với hành động khác
 * @param actorId             người thực hiện (người dùng hệ thống khi do job hay handler làm); tên hiển thị tra ở API người dùng
 * @param occurredAt          thời điểm
 * @param comment             ý kiến của người thao tác, {@code null} khi không có (luôn có khi {@link Action#RETURN})
 * @param separationException {@code true} khi lần {@link Action#APPROVE} này dùng ngoại lệ tách nhiệm của Giám đốc
 */
public record DocumentHistoryEntry(
        Action action,
        @Nullable Integer levelNo,
        UUID actorId,
        Instant occurredAt,
        @Nullable String comment,
        boolean separationException) {

    /** Hành động ghi vào lịch sử. */
    public enum Action {

        /** Sửa chứng từ hoặc dòng của nó khi còn nháp (không có ý kiến; giao diện duyệt thường ẩn dòng này). */
        EDIT,

        /** Trình duyệt. */
        SUBMIT,

        /** Trả chứng từ chờ duyệt về nháp. */
        RETURN,

        /** Duyệt một cấp. */
        APPROVE
    }
}
