package vn.mep.hr.internal.timeclock;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một lượt quẹt, dòng của {@code hr.time_punch}. Chỉ mang mã thẻ và giờ, không có dữ liệu sinh trắc.
 *
 * @param employeeId người của lượt: lượt nhập tay ghi thẳng, lượt của máy tra theo thẻ hiệu lực ở ngày quẹt; trống khi thẻ chưa gán
 * @param createdBy  trống khi máy tự gửi
 */
public record TimePunch(
        UUID id,
        Source source,
        @Nullable UUID timeClockId,
        @Nullable String cardNo,
        @Nullable UUID employeeId,
        Instant punchedAt,
        @Nullable String reason,
        Instant createdAt,
        @Nullable UUID createdBy,
        @Nullable Instant voidedAt,
        @Nullable UUID voidedBy,
        @Nullable String voidReason) {

    /** Lượt vào hệ thống bằng đường nào. */
    public enum Source {
        DEVICE,
        FILE,
        MANUAL
    }
}
