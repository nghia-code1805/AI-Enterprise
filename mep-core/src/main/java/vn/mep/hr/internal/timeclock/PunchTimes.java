package vn.mep.hr.internal.timeclock;

import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Giờ quẹt chấp nhận được; dùng chung cho tệp, máy và lượt nhập tay. */
final class PunchTimes {

    /** Đồng hồ của máy được nhanh hơn giờ hệ thống tối đa chừng này. */
    static final Duration AHEAD = Duration.ofMinutes(10);

    static final Duration OLDEST = Duration.ofDays(366);

    private PunchTimes() {}

    /** Lý do không nhận giờ này; trống là nhận. */
    static @Nullable String problem(Instant punchedAt, Instant now) {
        if (punchedAt.isAfter(now.plus(AHEAD))) {
            return "Giờ quẹt ở tương lai; xem lại đồng hồ của máy.";
        }
        return punchedAt.isBefore(now.minus(OLDEST)) ? "Giờ quẹt cũ hơn 366 ngày." : null;
    }
}
