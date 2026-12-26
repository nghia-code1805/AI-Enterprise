package vn.mep.sales.internal.invoice;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Lần hủy một chứng từ bị từ chối phát hành: ai, lúc nào, vì sao (ADR 0069). */
public record EInvoiceCancellationView(Instant cancelledAt, UUID cancelledBy, String reason) {

    /** Trống khi chứng từ chưa hủy; ba cột cùng có hoặc cùng trống. */
    public static @Nullable EInvoiceCancellationView of(
            @Nullable Instant cancelledAt, @Nullable UUID cancelledBy, @Nullable String reason) {
        return cancelledAt == null || cancelledBy == null || reason == null
                ? null
                : new EInvoiceCancellationView(cancelledAt, cancelledBy, reason);
    }
}
